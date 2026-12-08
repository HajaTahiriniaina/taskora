package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.CardCommandPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.PositionShift;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/**
 * Écritures sur {@code card} (DML seulement, B-ADR-1) : numérotation par {@code LAST_INSERT_ID}
 * (B-ADR-4 point 1), décalages de positions par un seul {@code UPDATE} groupé, dates en heure de
 * Paris ({@link LegacyClock}), valeurs toujours liées.
 */
public class JdbcCardCommands implements CardCommandPort {
  /**
   * Accès imposé par l'index {@code IDX_161498D33DAE168B (list_id)} (Doctrine) aux lectures
   * verrouillantes et aux décalages d'une liste (B-ADR-4 : verrous de cartes pris sous le seul
   * verrou de <b>leur</b> liste). Sans lui, l'optimiseur choisit le parcours complet de la clé
   * primaire dès que la liste pèse lourd dans la table : le décompte {@code LOCK IN SHARE MODE} ou
   * le décalage d'une liste verrouille alors les cartes de toutes les listes, et deux écritures sur
   * deux listes différentes s'interbloquent (1213). Recherche par égalité sur {@code list_id} :
   * seules les entrées de la liste sont verrouillées, plus un verrou d'intervalle seul (qui
   * n'attend jamais) avant la première entrée de la liste suivante. Les entrées de cet index ne
   * changent qu'à l'insertion d'une carte et au changement de liste (les deux listes sont alors
   * verrouillées), jamais au simple changement de position.
   */
  private static final String BY_LIST = "card FORCE INDEX (IDX_161498D33DAE168B)";

  private final JdbcClient jdbc;
  private final LegacyClock clock;

  public JdbcCardCommands(JdbcClient jdbc, LegacyClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public int reserveNumber(BoardId board) {
    // Le verrou de la ligne board sérialise les créations, y compris contre Symfony. Première
    // instruction de la transaction : aucune lecture cohérente (instantané) ne la précède.
    jdbc.sql("UPDATE board SET card_seq = LAST_INSERT_ID(card_seq + 1) WHERE id = ?")
        .param(board.value())
        .update();
    return jdbc.sql("SELECT LAST_INSERT_ID()").query(Integer.class).single();
  }

  @Override
  public int settleNumber(BoardId board, int reserved) {
    // Tolérant : si card_seq est en retard sur MAX(number) (écriture hors séquence), on repart du
    // plus grand. Lecture cohérente, la dernière avant l'INSERT : elle ouvre l'instantané après les
    // lectures verrouillantes (sinon erreur 1020). Deux instructions : une sous-requête sur card
    // dans l'UPDATE poserait des verrous sur card et provoquerait des interblocages (1213).
    int highest =
        jdbc.sql("SELECT COALESCE(MAX(number), 0) FROM card WHERE board_id = ?")
            .param(board.value())
            .query(Integer.class)
            .single();
    if (highest < reserved) {
      return reserved;
    }
    jdbc.sql("UPDATE board SET card_seq = LAST_INSERT_ID(? + 1) WHERE id = ?")
        .param(highest)
        .param(board.value())
        .update();
    return jdbc.sql("SELECT LAST_INSERT_ID()").query(Integer.class).single();
  }

  @Override
  public int openCount(ListId list) {
    // Lecture verrouillante (état courant) : une lecture cohérente ouvrirait un instantané qui peut
    // ignorer la validation de la transaction précédente, puis refuser nos UPDATE (1020).
    return jdbc.sql(
            "SELECT COUNT(*) FROM "
                + BY_LIST
                + " WHERE list_id = ? AND archived_at IS NULL AND deleted_at IS NULL"
                + " LOCK IN SHARE MODE")
        .param(list.value())
        .query(Integer.class)
        .single();
  }

  @Override
  public CardId insert(NewCard card) {
    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql(
            "INSERT INTO card (title, position, completed, priority, created_at, list_id,"
                + " created_by_id, number, board_id) VALUES (?, ?, 0, 'none', ?, ?, ?, ?, ?)")
        .param(card.title())
        .param(card.position())
        .param(clock.toWall(card.createdAt()))
        .param(card.list().value())
        .param(card.createdBy().value())
        .param(card.number())
        .param(card.board().value())
        .update(keys);
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("identifiant de carte non renvoyé");
    }
    return new CardId(key.intValue());
  }

  @Override
  public Optional<ListId> listOf(CardId card) {
    return jdbc.sql("SELECT list_id FROM card WHERE id = ?")
        .param(card.value())
        .query((rs, n) -> new ListId(rs.getInt("list_id")))
        .optional();
  }

  @Override
  public Optional<LockedCard> lock(CardId card) {
    return jdbc.sql(
            "SELECT id, list_id, board_id, title, position, archived_at IS NOT NULL AS archived,"
                + " deleted_at IS NOT NULL AS trashed FROM card WHERE id = ? FOR UPDATE")
        .param(card.value())
        .query((rs, n) ->
            new LockedCard(
                new CardId(rs.getInt("id")),
                new ListId(rs.getInt("list_id")),
                new BoardId(rs.getInt("board_id")),
                SqlRows.text(rs, "title"),
                rs.getInt("position"),
                rs.getBoolean("archived"),
                rs.getBoolean("trashed")))
        .optional();
  }

  @Override
  public void shift(ListId list, PositionShift.Shift shift, CardId except) {
    jdbc.sql(
            "UPDATE "
                + BY_LIST
                + " SET position = position + ? WHERE list_id = ? AND archived_at IS NULL"
                + " AND deleted_at IS NULL AND position >= ? AND position <= ? AND id <> ?")
        .param(shift.delta())
        .param(list.value())
        .param(shift.from())
        .param(shift.to())
        .param(except.value())
        .update();
  }

  @Override
  public void place(CardId card, ListId list, int position) {
    jdbc.sql("UPDATE card SET list_id = ?, position = ? WHERE id = ?")
        .param(list.value())
        .param(position)
        .param(card.value())
        .update();
  }

  @Override
  public void setPosition(CardId card, int position) {
    jdbc.sql("UPDATE card SET position = ? WHERE id = ?")
        .param(position)
        .param(card.value())
        .update();
  }

  @Override
  public void archive(CardId card, Instant at) {
    jdbc.sql("UPDATE card SET archived_at = ?, position = -1 WHERE id = ?")
        .param(clock.toWall(at))
        .param(card.value())
        .update();
  }

  @Override
  public void unarchive(CardId card, int position) {
    jdbc.sql("UPDATE card SET archived_at = NULL, position = ? WHERE id = ?")
        .param(position)
        .param(card.value())
        .update();
  }

  @Override
  public void trash(CardId card, UserId by, Instant at) {
    jdbc.sql("UPDATE card SET deleted_at = ?, deleted_by_id = ?, position = -1 WHERE id = ?")
        .param(clock.toWall(at))
        .param(by.value())
        .param(card.value())
        .update();
  }

  @Override
  public void untrash(CardId card, @Nullable Integer position) {
    if (position == null) {
      jdbc.sql("UPDATE card SET deleted_at = NULL, deleted_by_id = NULL WHERE id = ?")
          .param(card.value())
          .update();
      return;
    }
    jdbc.sql("UPDATE card SET deleted_at = NULL, deleted_by_id = NULL, position = ? WHERE id = ?")
        .param(position)
        .param(card.value())
        .update();
  }

  @Override
  public List<UserId> assignees(CardId card) {
    return jdbc.sql("SELECT user_id FROM card_assignee WHERE card_id = ? ORDER BY user_id")
        .param(card.value())
        .query((rs, n) -> new UserId(rs.getInt("user_id")))
        .list();
  }
}
