package com.taskora.notification.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ChildJvm;
import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.T3TestBase;
import com.taskora.notification.support.VerifyJvm;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-NOTIF-035 (critique) — {@code --notification.push-drain=send|abandon} en JVM fille. Les
 * abonnements visent un hôte hors liste blanche : un envoi « tenté » se voit dans la base, sans
 * aucun appel réseau.
 */
@DirtiesContext
class PushDrainCommandIT extends T3TestBase {
  private static final String MODE = "--notification.push-drain=";

  /** Vrai dès qu'une exécution n'a pas pris fin seule (commande absente : le serveur démarre). */
  private static boolean stalled;

  private static final String FORBIDDEN =
      "https://hors-liste.exemple.test/" + Sentinels.ENDPOINT_PATH;
  private static final String PAYLOAD = "{\"body\":\"" + Sentinels.MESSAGE + "\"}";

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  private static ChildJvm.Result run(String jdbcUrl, String... args) {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("NOTIFICATION_DB_URL", jdbcUrl);
    env.put("NOTIFICATION_DB_PASSWORD", NotificationDatabase.NOTIFICATION_PASSWORD);
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    env.put("NOTIFICATION_PUSH_RELAY_ENABLED", "false");
    assertThat(stalled)
        .as("une exécution précédente n'a pas pris fin : commande absente")
        .isFalse();
    ChildJvm.Result r = VerifyJvm.run(env, 90, args);
    stalled = r.timedOut();
    assertThat(r.timedOut()).as("la commande se termine seule : %s", r.output()).isFalse();
    assertThat(r.output()).doesNotContain("Tomcat started").doesNotContain("Tomcat initialized");
    List<String> secrets = new ArrayList<>(Sentinels.secrets());
    secrets.add("hors-liste.exemple.test");
    secrets.add(BROWSER.p256dh());
    secrets.add(BROWSER.auth());
    assertThat(r.output()).doesNotContain(secrets);
    return r;
  }

  private static ChildJvm.Result drain(String... args) {
    return run(NotificationDatabase.jdbcUrl("taskora"), args);
  }

  private static long pending(Instant availableAt, Instant expiresAt) {
    Instant now = Instant.now();
    return delivery(BOB, null, PAYLOAD, "PENDING", 0, availableAt, now.minusSeconds(60), expiresAt);
  }

  private static long mothersInStatus(String status) {
    return NotificationDatabase.count(
        "SELECT COUNT(*) FROM notification.push_delivery WHERE subscription_id IS NULL"
            + " AND status = ?",
        status);
  }

  @Test
  @DisplayName("SC-NOTIF-035 send : chaque ligne due traitée une seule fois, file vide → 0")
  void sendDue() {
    device(9801, BOB, FORBIDDEN);
    Instant now = Instant.now();
    for (int i = 0; i < 60; i++) {
      pending(now.minusSeconds(1), now.plusSeconds(3_600));
    }

    ChildJvm.Result r = drain(MODE + "send");

    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(mothersInStatus("DONE")).isEqualTo(60);
    assertThat(deliveries()).hasSize(120);
    assertThat(deliveries()).extracting(d -> d.get("status")).doesNotContain("PENDING");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-035 send : attente d'un nouvel essai non forcée, expirée → FAILED, reste → 2")
  void sendWithFutureRows() {
    device(9801, BOB, FORBIDDEN);
    Instant now = Instant.now();
    long due = pending(now.minusSeconds(1), now.plusSeconds(3_600));
    long later = pending(now.plusSeconds(600), now.plusSeconds(3_600));
    long expired = pending(now.minusSeconds(1), now.minusSeconds(1));
    Object availableAt = row(later).get("available_at");

    ChildJvm.Result r = drain(MODE + "send", "--notification.push-drain.timeout=PT2S");

    assertThat(r.exitCode()).as(r.output()).isEqualTo(2);
    assertThat(row(due).get("status")).isEqualTo("DONE");
    assertThat(row(expired).get("status")).isEqualTo("FAILED");
    assertThat(row(later).get("status")).isEqualTo("PENDING");
    assertThat(row(later).get("available_at")).isEqualTo(availableAt);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-035 abandon : attend 30 s, toutes les PENDING → FAILED « abandoned », sans envoi")
  void abandon() {
    device(9801, BOB, FORBIDDEN);
    Instant now = Instant.now();
    pending(now.minusSeconds(1), now.plusSeconds(3_600));
    pending(now.plusSeconds(20), now.plusSeconds(3_600));
    pending(now.plusSeconds(600), now.plusSeconds(3_600));
    long done =
        delivery(BOB, null, PAYLOAD, "DONE", 0, now, now.minusSeconds(60), now.plusSeconds(60));
    long start = System.nanoTime();

    ChildJvm.Result r = drain(MODE + "abandon");

    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .isGreaterThanOrEqualTo(Duration.ofSeconds(30));
    assertThat(r.exitCode()).as(r.output()).isZero();
    assertThat(deliveries()).hasSize(4);
    assertThat(row(done).get("status")).isEqualTo("DONE");
    assertThat(deliveries().stream().filter(d -> ((Number) d.get("id")).longValue() != done))
        .allSatisfy(d -> {
          assertThat(d.get("status")).isEqualTo("FAILED");
          assertThat(d.get("last_error")).isEqualTo("abandoned");
        });
  }

  @Test
  @DisplayName("SC-NOTIF-035 send sur une file vide : 0")
  void empty() {
    ChildJvm.Result r = drain(MODE + "send");
    assertThat(r.exitCode()).as(r.output()).isZero();
  }

  @ParameterizedTest(name = "mode \"{0}\"")
  @ValueSource(strings = {"", "tout", "SEND"})
  @DisplayName("SC-NOTIF-035 mode inconnu : 1, aucune ligne touchée")
  void unknownMode(String mode) {
    Instant now = Instant.now();
    long id = pending(now.minusSeconds(1), now.plusSeconds(3_600));

    ChildJvm.Result r = drain(MODE + mode);

    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(row(id).get("status")).isEqualTo("PENDING");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"send", "abandon"})
  @DisplayName("SC-NOTIF-035 base injoignable : 1")
  void unreachableDatabase(String mode) {
    ChildJvm.Result r = run("jdbc:mariadb://127.0.0.1:9/taskora", MODE + mode);
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
  }
}
