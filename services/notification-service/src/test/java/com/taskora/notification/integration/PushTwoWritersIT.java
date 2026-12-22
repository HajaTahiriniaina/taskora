package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.PushT2TestConfig;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-NOTIF-031 (volet T2) — Symfony et notification-service écrivent la même table : ligne
 * supprimée par Symfony entre la lecture de l'abonnement et le rapport d'envoi, et ligne de
 * notification-service relue comme Symfony la lit.
 */
class PushTwoWritersIT extends PushConfiguredTestBase {
  private static final int DEVICE = 821;
  private static final String ENDPOINT = fcm("deux-ecrivains");

  /** « Symfony » (SQL root) supprime la ligne juste avant l'envoi. */
  private AtomicBoolean deletedBeforeSend() {
    device(DEVICE, BOB, ENDPOINT, "2026-12-01 10:00:00");
    AtomicBoolean done = new AtomicBoolean();
    PushT2TestConfig.beforeNextSend(() -> {
      NotifData.exec("DELETE FROM taskora.push_subscription WHERE id = " + DEVICE);
      done.set(true);
    });
    return done;
  }

  @Test
  @DisplayName("SC-NOTIF-031 supprimé par Symfony puis 410 (Expired) : 400 de refus, jamais de 500")
  void expiredAfterConcurrentDelete() {
    AtomicBoolean done = deletedBeforeSend();
    stub(410);
    assertError(test(BOB, ENDPOINT), 400, REFUSED_MESSAGE);
    assertThat(done).isTrue();
    assertThat(pushRequests()).hasSize(1);
    assertThat(rows()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-031 supprimé par Symfony puis 201 (Delivered) : 200, UPDATE de 0 ligne sans erreur")
  void deliveredAfterConcurrentDelete() {
    AtomicBoolean done = deletedBeforeSend();
    stub(201);
    assertThat(jsonOk(test(BOB, ENDPOINT)).get("sent").asBoolean()).isTrue();
    assertThat(done).isTrue();
    assertThat(rows()).as("la ligne n'est pas recréée").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-031 ligne créée par notification-service relue par la requête de Symfony (hash,"
          + " colonnes, dates de Paris)")
  void readableBySymfony() {
    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    PushT2TestConfig.freezeAt(now);
    int id = idOf(subscribe(BOB, subscription(ENDPOINT)));
    List<Map<String, Object>> found =
        NotificationDatabase.query(
            "SELECT id, kind, endpoint, p256dh, auth, device, user_id,"
                + " DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS created_at, last_success_at"
                + " FROM taskora.push_subscription WHERE endpoint_hash = ?",
            sha256(ENDPOINT));
    assertThat(found).hasSize(1);
    Map<String, Object> row = found.getFirst();
    assertThat(row.get("id")).isEqualTo(id);
    assertThat(row.get("kind")).isEqualTo("web");
    assertThat(row.get("endpoint")).isEqualTo(ENDPOINT);
    assertThat(row.get("p256dh")).isEqualTo(BROWSER.p256dh());
    assertThat(row.get("auth")).isEqualTo(BROWSER.auth());
    assertThat(row.get("device")).isEqualTo("Firefox de test");
    assertThat(row.get("user_id")).isEqualTo(BOB);
    assertThat(row.get("created_at"))
        .isEqualTo(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(now.atZone(ZoneId.of("Europe/Paris"))));
    assertThat(row.get("last_success_at")).isNull();
  }
}
