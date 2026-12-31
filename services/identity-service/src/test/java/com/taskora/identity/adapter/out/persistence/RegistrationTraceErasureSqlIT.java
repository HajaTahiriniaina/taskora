package com.taskora.identity.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.MariaDbContainerSupport;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;

/**
 * SC-IDENT-037 : docs/ops/effacement-traces-inscription.sql, exécuté tel quel par le client mariadb
 * du conteneur, comme sur une installation.
 */
class RegistrationTraceErasureSqlIT extends ApiTestBase {
  private static final Path SCRIPT = Path.of("../../docs/ops/effacement-traces-inscription.sql");
  private static final String IN_CONTAINER = "/tmp/effacement-traces-inscription.sql";
  private static final String EMAIL = "sentinelle-adresse@exemple.test";
  private static final String NAME = "Sentinelle-Nom";

  @BeforeEach
  void oldRows() {
    insert(
        1,
        "UserRegistered",
        "broker",
        "HELD",
        """
        {"eventId":"e1","version":1,"userId":7,"email":"%s","name":"%s","avatarColor":"#14b8a6","type":"UserRegistered"}
        """);
    insert(
        2,
        "UserProfileUpdated",
        "broker",
        "HELD",
        """
        {"eventId":"e2","version":1,"userId":7,"name":"%2$s","avatarColor":"#14b8a6","changed":["name"],"type":"UserProfileUpdated"}
        """);
    insert(
        3,
        "InvitationClaimRequested",
        "symfony-invitations",
        "DELIVERED",
        """
        {"eventId":"e3","userId":7,"email":"%s"}
        """);
    insert(
        4,
        "InvitationClaimRequested",
        "symfony-invitations",
        "PENDING",
        """
        {"eventId":"e4","userId":7,"email":"%s"}
        """);
    insert(
        5,
        "InvitationClaimRequested",
        "symfony-invitations",
        "FAILED",
        """
        {"eventId":"e5","userId":7,"email":"%s"}
        """);
    // Déjà au nouveau format : rien à effacer.
    insert(
        6,
        "UserRegistered",
        "broker",
        "HELD",
        """
        {"eventId":"e6","version":2,"userId":8,"avatarColor":"#14b8a6","type":"UserRegistered"}
        """);
  }

  @Test
  @DisplayName(
      "SC-IDENT-037 — HELD et DELIVERED sans nom ni e-mail, autres clés gardées ; PENDING, FAILED et autres colonnes intactes")
  void erasesOnlyHeldAndDelivered() throws Exception {
    List<Map<String, Object>> before = rows();

    ExecResult result = runScript();

    assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    List<Map<String, Object>> after = rows();
    assertThat(after).hasSize(6);
    assertPayload(
        after.getFirst(),
        """
        {"eventId":"e1","version":1,"userId":7,"avatarColor":"#14b8a6","type":"UserRegistered"}
        """);
    assertPayload(
        after.get(1),
        """
        {"eventId":"e2","version":1,"userId":7,"avatarColor":"#14b8a6","changed":["name"],"type":"UserProfileUpdated"}
        """);
    assertPayload(after.get(2), "{\"eventId\":\"e3\",\"userId\":7}");
    // PENDING, FAILED et la ligne déjà propre : à l'octet près.
    assertThat(after.subList(3, 6)).isEqualTo(before.subList(3, 6));
    for (int i = 0; i < before.size(); i++) {
      before.get(i).remove("payload");
      after.get(i).remove("payload");
    }
    assertThat(after).as("autres colonnes").isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IDENT-037 — seconde exécution sans effet")
  void idempotent() throws Exception {
    assertThat(runScript().getExitCode()).isZero();
    List<Map<String, Object>> once = rows();

    ExecResult second = runScript();

    assertThat(second.getExitCode()).as(second.getStderr()).isZero();
    assertThat(rows()).isEqualTo(once);
    assertThat(second.getStdout()).contains("lignes modifiees\t0");
  }

  @Test
  @DisplayName(
      "SC-IDENT-037 — la sortie donne des nombres avant et après, jamais un nom ni un e-mail")
  void printsOnlyCounts() throws Exception {
    ExecResult result = runScript();

    assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    assertThat(result.getStdout().lines())
        .contains(
            "avant\tDELIVERED\t1\t1",
            "avant\tFAILED\t1\t1",
            "avant\tHELD\t3\t2",
            "avant\tPENDING\t1\t1",
            "lignes modifiees\t3",
            "apres\tDELIVERED\t1\t0",
            "apres\tFAILED\t1\t1",
            "apres\tHELD\t3\t0",
            "apres\tPENDING\t1\t1");
    assertThat(result.getStdout() + result.getStderr())
        .doesNotContainIgnoringCase(EMAIL)
        .doesNotContainIgnoringCase(NAME);
  }

  /** Mot de passe lu dans l'environnement du conteneur, jamais en argument ni affiché. */
  private static ExecResult runScript() throws Exception {
    MariaDBContainer container = MariaDbContainerSupport.container();
    container.copyFileToContainer(MountableFile.forHostPath(SCRIPT), IN_CONTAINER);
    return container.execInContainer(
        "sh",
        "-c",
        "MYSQL_PWD=\"${MARIADB_ROOT_PASSWORD:-$MYSQL_ROOT_PASSWORD}\" mariadb -uroot < "
            + IN_CONTAINER);
  }

  private static void insert(
      int id, String type, String destination, String status, String payload) {
    MariaDbContainerSupport.rootExecute(
        List.of(
            """
            INSERT INTO identity.outbox_message
              (id, event_id, type, destination, aggregate_id, payload, occurred_at, available_at, status, attempts)
            VALUES (%d, UUID(), '%s', '%s', 7, '%s', '2026-12-01 10:00:00', '2026-12-01 10:00:00', '%s', 1)
            """
                .formatted(id, type, destination, payload.formatted(EMAIL, NAME).strip(), status)));
  }

  private static List<Map<String, Object>> rows() {
    return query("SELECT * FROM identity.outbox_message ORDER BY id");
  }

  private static void assertPayload(Map<String, Object> row, String expected) {
    JsonNode actual = JSON.readTree((String) row.get("payload"));
    assertThat(actual).isEqualTo(JSON.readTree(expected));
  }
}
