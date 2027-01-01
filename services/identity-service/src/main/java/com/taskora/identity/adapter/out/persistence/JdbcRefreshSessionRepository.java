package com.taskora.identity.adapter.out.persistence;

import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.domain.model.Fingerprint;
import com.taskora.identity.domain.model.RefreshSession;
import com.taskora.identity.domain.model.UserId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/**
 * Tables refresh_session et refresh_token (V3, V4), dates en UTC. SQL direct, dans la transaction
 * JPA en cours (même DataSource) : aucune copie en mémoire ne masque une ligne verrouillée.
 *
 * <p>FORCE INDEX : sur une petite table, MariaDB préfère un parcours complet, qui verrouillerait
 * les sessions des autres comptes.
 */
public class JdbcRefreshSessionRepository implements RefreshSessionRepositoryPort {
  private final JdbcClient jdbc;

  public JdbcRefreshSessionRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<SessionRef> findByToken(Fingerprint token) {
    return jdbc.sql(
            "SELECT s.id, s.user_id FROM refresh_token t"
                + " JOIN refresh_session s ON s.id = t.session_id WHERE t.token_hash = :token")
        .param("token", token.hex())
        .query((rs, row) -> new SessionRef(rs.getLong("id"), new UserId(rs.getInt("user_id"))))
        .optional();
  }

  @Override
  public Optional<RefreshSession> lock(long sessionId) {
    return jdbc.sql(
            "SELECT user_id, password_fingerprint, current_token, previous_token, started_at,"
                + " ends_at, revoked_at FROM refresh_session WHERE id = :id FOR UPDATE")
        .param("id", sessionId)
        .query((rs, row) -> toSession(rs))
        .optional();
  }

  @Override
  public void insert(RefreshSession session) {
    GeneratedKeyHolder key = new GeneratedKeyHolder();
    jdbc.sql(
            "INSERT INTO refresh_session"
                + " (user_id, password_fingerprint, current_token, started_at, ends_at)"
                + " VALUES (:user, :password, :current, :started, :ends)")
        .param("user", session.userId().value())
        .param("password", session.password().hex())
        .param("current", session.current().hex())
        .param("started", utc(session.startedAt()))
        .param("ends", utc(session.endsAt()))
        .update(key, "id");
    insertToken(required(key.getKey()).longValue(), session.current());
  }

  @Override
  public void rotate(long sessionId, RefreshSession session) {
    jdbc.sql(
            "UPDATE refresh_session SET current_token = :current, previous_token = :previous,"
                + " ends_at = :ends WHERE id = :id")
        .param("current", session.current().hex())
        .param("previous", session.previous().map(Fingerprint::hex).orElse(null))
        .param("ends", utc(session.endsAt()))
        .param("id", sessionId)
        .update();
    insertToken(sessionId, session.current());
  }

  @Override
  public void revoke(long sessionId, Instant now) {
    jdbc.sql(
            "UPDATE refresh_session SET revoked_at = :now, ends_at = LEAST(ends_at, :now)"
                + " WHERE id = :id AND revoked_at IS NULL")
        .param("now", utc(now))
        .param("id", sessionId)
        .update();
  }

  @Override
  public void revokeAll(UserId userId, Instant now) {
    jdbc.sql(
            "UPDATE refresh_session FORCE INDEX (ix_refresh_session_user)"
                + " SET revoked_at = :now, ends_at = LEAST(ends_at, :now)"
                + " WHERE user_id = :user AND revoked_at IS NULL")
        .param("now", utc(now))
        .param("user", userId.value())
        .update();
  }

  @Override
  public int purgeEndedBefore(Instant before, int limit) {
    List<Long> ids =
        jdbc.sql(
                "SELECT id FROM refresh_session FORCE INDEX (ix_refresh_session_end)"
                    + " WHERE ends_at < :before"
                    + " ORDER BY ends_at LIMIT :limit FOR UPDATE SKIP LOCKED")
            .param("before", utc(before))
            .param("limit", limit)
            .query((rs, row) -> rs.getLong("id"))
            .list();
    // Une par une, par clé primaire : avec IN, MariaDB peut parcourir la table et attendre une
    // ligne
    // sautée. refresh_token suit par la clé étrangère (ON DELETE CASCADE).
    for (Long id : ids) {
      jdbc.sql("DELETE FROM refresh_session WHERE id = :id").param("id", id).update();
    }
    return ids.size();
  }

  private void insertToken(long sessionId, Fingerprint token) {
    jdbc.sql("INSERT INTO refresh_token (token_hash, session_id) VALUES (:token, :session)")
        .param("token", token.hex())
        .param("session", sessionId)
        .update();
  }

  private static RefreshSession toSession(ResultSet rs) throws SQLException {
    return new RefreshSession(
        new UserId(rs.getInt("user_id")),
        new Fingerprint(required(rs.getString("password_fingerprint"))),
        new Fingerprint(required(rs.getString("current_token"))),
        Optional.ofNullable(rs.getString("previous_token")).map(Fingerprint::new),
        instant(rs, "started_at"),
        instant(rs, "ends_at"),
        rs.getObject("revoked_at", LocalDateTime.class) != null);
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    return required(rs.getObject(column, LocalDateTime.class)).toInstant(ZoneOffset.UTC);
  }

  /** Colonne NOT NULL, ou clé générée. */
  private static <T> @NonNull T required(@Nullable T value) {
    if (value == null) {
      throw new IllegalStateException("Valeur obligatoire absente de refresh_session");
    }
    return value;
  }

  private static LocalDateTime utc(Instant instant) {
    return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
