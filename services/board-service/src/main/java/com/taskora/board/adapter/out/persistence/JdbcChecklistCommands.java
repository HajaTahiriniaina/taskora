package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.ChecklistCommandPort;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ChecklistItemId;
import java.util.Optional;
import java.util.OptionalInt;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/** Écritures sur {@code checklist_item} (DML seulement, valeurs liées). */
public class JdbcChecklistCommands implements ChecklistCommandPort {
  private final JdbcClient jdbc;

  public JdbcChecklistCommands(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean lockCard(CardId card) {
    return jdbc.sql("SELECT id FROM card WHERE id = ? FOR UPDATE")
        .param(card.value())
        .query((rs, n) -> rs.getInt("id"))
        .optional()
        .isPresent();
  }

  // Invariant (E25) : le verrou card (lockCard, FOR UPDATE) est pris avant cette lecture,
  // qui doit rester la première lecture cohérente (non verrouillante) de la transaction : en
  // REPEATABLE READ, l'instantané naît à la première lecture cohérente, donc ici après le verrou,
  // et voit la dernière position validée par l'écrivain précédent. Toute lecture non verrouillante
  // ajoutée avant (dans le cas d'utilisation ou un adapter) fige un instantané antérieur au verrou
  // et casse l'invariant. Pas de FOR UPDATE ici (verrous de gap face aux écritures Symfony, ordre
  // des verrous modifié). Preuve : ChecklistConcurrencyIT.
  @Override
  public OptionalInt maxPosition(CardId card) {
    return jdbc.sql(
            "SELECT position FROM checklist_item WHERE card_id = ? ORDER BY position DESC LIMIT 1")
        .param(card.value())
        .query((rs, n) -> rs.getInt("position"))
        .optional()
        .map(OptionalInt::of)
        .orElse(OptionalInt.empty());
  }

  @Override
  public ChecklistItemId insert(CardId card, String content, int position) {
    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql("INSERT INTO checklist_item (content, done, position, card_id) VALUES (?, 0, ?, ?)")
        .param(content)
        .param(position)
        .param(card.value())
        .update(keys);
    Number key = keys.getKey();
    if (key == null) {
      throw new IllegalStateException("identifiant d'élément non renvoyé");
    }
    return new ChecklistItemId(key.intValue());
  }

  @Override
  public Optional<ItemState> lock(ChecklistItemId item) {
    return jdbc.sql(
            "SELECT id, card_id, content, done, position FROM checklist_item"
                + " WHERE id = ? FOR UPDATE")
        .param(item.value())
        .query((rs, n) ->
            new ItemState(
                new ChecklistItemId(rs.getInt("id")),
                new CardId(rs.getInt("card_id")),
                SqlRows.text(rs, "content"),
                rs.getBoolean("done"),
                rs.getInt("position")))
        .optional();
  }

  @Override
  public void setDone(ChecklistItemId item, boolean done) {
    jdbc.sql("UPDATE checklist_item SET done = ? WHERE id = ?")
        .param(done ? 1 : 0)
        .param(item.value())
        .update();
  }

  @Override
  public void setContent(ChecklistItemId item, String content) {
    jdbc.sql("UPDATE checklist_item SET content = ? WHERE id = ?")
        .param(content)
        .param(item.value())
        .update();
  }

  @Override
  public void delete(ChecklistItemId item) {
    jdbc.sql("DELETE FROM checklist_item WHERE id = ?").param(item.value()).update();
  }
}
