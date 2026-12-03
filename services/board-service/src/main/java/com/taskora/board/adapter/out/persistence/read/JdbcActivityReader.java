package com.taskora.board.adapter.out.persistence.read;

import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.SqlRows;
import com.taskora.board.application.port.in.ActivityView;
import com.taskora.board.application.port.in.ActorView;
import com.taskora.board.application.port.in.UserView;
import com.taskora.board.application.port.out.ActivityReaderPort;
import com.taskora.board.domain.model.CardId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Historique d'une carte : une requête pour le curseur, une pour la page, acteurs compris par
 * jointure (B-ADR-8). Ordre {@code created_at} puis {@code id} décroissants, curseur par clé {@code
 * (created_at, id)} : une entrée de board-service et une entrée de Symfony écrites dans la même
 * seconde se départagent par {@code id}, sans doublon ni trou.
 */
public class JdbcActivityReader implements ActivityReaderPort {
  private static final String SELECT =
      "SELECT a.id, a.type, a.data, a.created_at, a.external_actor, u.id AS user_id, u.name,"
          + " u.email, u.avatar_color FROM activity a LEFT JOIN `user` u ON u.id = a.actor_id"
          + " WHERE a.card_id = :card";

  private static final String ORDER = " ORDER BY a.created_at DESC, a.id DESC LIMIT :limit";

  private static final String AFTER_CURSOR =
      " AND (a.created_at < :at OR (a.created_at = :at AND a.id < :id))";

  private final JdbcClient jdbc;
  private final LegacyClock clock;

  public JdbcActivityReader(JdbcClient jdbc, LegacyClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  /** Toujours exécutée, même sans {@code before} : le nombre de requêtes est constant. */
  @Override
  public Optional<Cursor> cursor(long id, CardId card) {
    return jdbc.sql("SELECT created_at, id FROM activity WHERE id = :id AND card_id = :card")
        .param("id", id)
        .param("card", card.value())
        .query((rs, n) -> new Cursor(SqlRows.wall(rs, "created_at"), rs.getInt("id")))
        .optional();
  }

  @Override
  public List<ActivityView> page(CardId card, Optional<Cursor> after, int limit) {
    JdbcClient.StatementSpec statement;
    if (after.isPresent()) {
      Cursor cursor = after.get();
      statement =
          jdbc.sql(SELECT + AFTER_CURSOR + ORDER)
              .param("card", card.value())
              .param("at", cursor.createdAt())
              .param("id", cursor.id())
              .param("limit", limit);
    } else {
      statement = jdbc.sql(SELECT + ORDER).param("card", card.value()).param("limit", limit);
    }
    return statement.query((rs, n) -> view(rs)).list();
  }

  private ActivityView view(ResultSet rs) throws SQLException {
    LocalDateTime createdAt = SqlRows.wall(rs, "created_at");
    return new ActivityView(
        rs.getInt("id"),
        SqlRows.text(rs, "type"),
        SqlRows.text(rs, "data"),
        actor(rs),
        clock.fromWall(createdAt));
  }

  /** L'acteur externe l'emporte ; un compte supprimé donne l'acteur « Utilisateur supprimé ». */
  private static ActorView actor(ResultSet rs) throws SQLException {
    String external = rs.getString("external_actor");
    if (external != null && !external.isEmpty() && !"0".equals(external)) {
      return ActorView.external(external);
    }
    int userId = rs.getInt("user_id");
    if (rs.wasNull()) {
      return ActorView.deleted();
    }
    return ActorView.of(
        new UserView(
            userId,
            SqlRows.text(rs, "name"),
            SqlRows.text(rs, "email"),
            SqlRows.text(rs, "avatar_color")));
  }
}
