package com.taskora.identity.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort.SessionRef;
import com.taskora.identity.application.port.out.UnitOfWorkPort;
import com.taskora.identity.domain.model.Fingerprint;
import com.taskora.identity.domain.model.RefreshSession;
import com.taskora.identity.domain.model.UserId;
import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.MariaDbContainerSupport;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

/** SC-MOB-021, 022, 028 : tables des sessions, avec les seuls droits du compte identity. */
class RefreshSessionPersistenceIT extends ApiTestBase {
  private static final Instant LOGIN = Instant.parse("2027-07-01T10:00:00Z");
  private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

  @Autowired RefreshSessionRepositoryPort repository;
  @Autowired UnitOfWorkPort uow;

  private UserId user;

  @BeforeEach
  void account() throws Exception {
    registeredToken("Camille", "camille@exemple.test", "motdepasse");
    user = new UserId(1);
  }

  private static Fingerprint hash(String c) {
    return new Fingerprint(c.repeat(64));
  }

  private SessionRef open(String token) {
    RefreshSession s = RefreshSession.open(user, hash("f"), hash(token), LOGIN);
    uow.inTransaction(() -> {
      repository.insert(s);
      return s;
    });
    return repository.findByToken(hash(token)).orElseThrow();
  }

  private RefreshSession read(SessionRef ref) {
    return uow.inTransaction(() -> repository.lock(ref.sessionId())).orElseThrow();
  }

  @Test
  @DisplayName("SC-MOB-021 écriture puis relecture, dates en UTC quel que soit le fuseau")
  void roundTrip() {
    SessionRef ref = open("a");

    assertThat(ref.userId()).isEqualTo(user);
    assertThat(read(ref)).isEqualTo(RefreshSession.open(user, hash("f"), hash("a"), LOGIN));
    Map<String, Object> row =
        query(
                "SELECT CAST(started_at AS CHAR) AS s, CAST(ends_at AS CHAR) AS e"
                    + " FROM identity.refresh_session")
            .getFirst();
    assertThat(row.get("s")).isEqualTo("2027-07-01 10:00:00.000000");
    assertThat(row.get("e")).isEqualTo("2027-08-30 10:00:00.000000");
  }

  @Test
  @DisplayName("SC-MOB-024 rotation : l'ancien jeton mène toujours à la session")
  void rotate() {
    SessionRef ref = open("a");
    RefreshSession next =
        new RefreshSession(
            user, hash("f"), hash("b"), Optional.of(hash("a")), LOGIN, LOGIN.plusSeconds(9), false);
    uow.inTransaction(() -> {
      repository.rotate(ref.sessionId(), next);
      return next;
    });

    assertThat(read(ref)).isEqualTo(next);
    assertThat(repository.findByToken(hash("a"))).contains(ref);
    assertThat(repository.findByToken(hash("b"))).contains(ref);
    assertThat(repository.findByToken(hash("c"))).isEmpty();
  }

  @Test
  @DisplayName("SC-MOB-028 révocation : fin avancée à cet instant, jamais repoussée ni réécrite")
  void revoke() {
    SessionRef ref = open("a");
    Instant first = LOGIN.plusSeconds(60);
    repository.revoke(ref.sessionId(), first);
    repository.revoke(ref.sessionId(), first.plusSeconds(60));
    repository.revokeAll(user, first.plusSeconds(120));

    assertThat(read(ref).revoked()).isTrue();
    assertThat(read(ref).endsAt()).isEqualTo(first);

    SessionRef expired = open("b");
    repository.revokeAll(user, LOGIN.plusSeconds(61 * 86_400));
    assertThat(read(expired).endsAt()).isEqualTo(LOGIN.plusSeconds(60 * 86_400));
  }

  @Test
  @DisplayName("SC-MOB-021 clé étrangère : pas de session sans compte, suppression en cascade")
  void schema() {
    assertThat(
            query(
                "SELECT table_name AS t, referenced_table_name AS r, delete_rule AS d"
                    + " FROM information_schema.referential_constraints"
                    + " WHERE constraint_schema = 'identity' ORDER BY table_name"))
        .extracting(r -> r.get("t") + " -> " + r.get("r") + " " + r.get("d"))
        .containsExactly(
            "refresh_session -> user_account CASCADE", "refresh_token -> refresh_session CASCADE");
  }

  @Test
  @DisplayName("SC-MOB-021 retour à l'image précédente : ses seules migrations V1 et V2 passent")
  void previousImageStillStarts(@TempDir Path dir) throws Exception {
    for (String file : List.of("V1__create_user_account.sql", "V2__create_outbox_message.sql")) {
      Files.copy(MIGRATIONS.resolve(file), dir.resolve(file));
    }
    Flyway previous =
        Flyway.configure()
            .dataSource(
                MariaDbContainerSupport.jdbcUrl("identity"),
                MariaDbContainerSupport.IDENTITY_USER,
                MariaDbContainerSupport.IDENTITY_PASSWORD)
            .schemas("identity")
            .createSchemas(false)
            .locations("filesystem:" + dir)
            .load();

    assertThatCode(previous::migrate).doesNotThrowAnyException();
  }
}
