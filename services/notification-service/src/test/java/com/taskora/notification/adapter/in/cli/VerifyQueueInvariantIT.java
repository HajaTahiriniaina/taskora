package com.taskora.notification.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ChildJvm;
import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.T3TestBase;
import com.taskora.notification.support.VerifyJvm;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-NOTIF-030 — compteurs V-N6 de la file. */
class VerifyQueueInvariantIT extends T3TestBase {
  private static final String FILE = "--notification.verify.baseline-file=";

  @TempDir Path tmp;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  private static ChildJvm.Result verify(String mode, Path file) {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("NOTIFICATION_DB_URL", NotificationDatabase.jdbcUrl("taskora"));
    env.put("NOTIFICATION_DB_PASSWORD", NotificationDatabase.NOTIFICATION_PASSWORD);
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    ChildJvm.Result r = VerifyJvm.run(env, 60, "--notification.verify=" + mode, FILE + file);
    assertThat(r.timedOut()).as(r.output()).isFalse();
    return r;
  }

  private static void row(String status, int availableSecondsAgo, String lastError) {
    Instant now = Instant.now();
    long id =
        delivery(
            BOB,
            null,
            "{}",
            status,
            0,
            now.minusSeconds(availableSecondsAgo),
            now.minusSeconds(600),
            now.plusSeconds(3_600));
    if (lastError != null) {
      NotificationDatabase.rootExecute(
          java.util.List.of(
              "UPDATE notification.push_delivery SET last_error = '"
                  + lastError
                  + "' WHERE id = "
                  + id));
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 V-N6 : PENDING en retard de plus de 2 min et FAILED hors « abandoned » ; check"
          + " renvoie 2")
  void countsQueue() {
    Path file = tmp.resolve("etat.json");
    ChildJvm.Result baseline = verify("baseline", file);
    assertThat(baseline.exitCode()).as(baseline.output()).isZero();
    assertThat(baseline.output()).contains("V-N6.en_attente_en_retard=0").contains("V-N6.echecs=0");
    assertThat(baseline.output().indexOf("V-N6."))
        .isGreaterThan(baseline.output().indexOf("V-N5."));

    row("PENDING", 180, null);
    row("PENDING", 60, null);
    row("FAILED", 180, "403 fcm.googleapis.com");
    row("FAILED", 180, null);
    row("FAILED", 180, "abandoned");
    row("DONE", 600, null);

    ChildJvm.Result check = verify("check", file);
    assertThat(check.exitCode()).as(check.output()).isEqualTo(2);
    assertThat(check.output()).contains("V-N6.en_attente_en_retard=1").contains("V-N6.echecs=2");
  }

  @Test
  @DisplayName("SC-NOTIF-030 un ancien fichier d'état sans V-N6 vaut 0")
  void oldStateFile() throws IOException {
    Path file = tmp.resolve("ancien.json");
    Files.writeString(file, "{\"version\":1,\"counters\":{}}");
    ChildJvm.Result same = verify("check", file);
    assertThat(same.exitCode()).as(same.output()).isZero();
    assertThat(same.output()).contains("V-N6.echecs=0");

    row("FAILED", 180, "403 fcm.googleapis.com");
    ChildJvm.Result more = verify("check", file);
    assertThat(more.exitCode()).as(more.output()).isEqualTo(2);
  }
}
