package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.notification.application.port.out.PushWakeUpPort;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.T3TestBase;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * SC-NOTIF-027 — les six croisements du §2.1, « Symfony » simulé en SQL : reçu {@code
 * taskora.internal_event_receipt} inséré en premier, puis notification.
 */
class CrossReceiptIT extends T3TestBase {
  @MockitoBean PushWakeUpPort wakeUp;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  private static String receiptSql(String eventId) {
    return "INSERT INTO taskora.internal_event_receipt (event_id, type, received_at) VALUES ('"
        + eventId
        + "', 'NotificationRequested', NOW())";
  }

  private static Map<String, Object> body(String eventId) {
    Map<String, Object> body = requested(BOB);
    body.put("eventId", eventId);
    return body;
  }

  private static void symfonyNotifies(Statement s, String eventId) throws SQLException {
    s.execute(receiptSql(eventId));
    s.execute(
        "INSERT INTO taskora.notification (type, message, is_read, created_at, recipient_id)"
            + " VALUES ('card_comment', 'Symfony', 0, NOW(), "
            + BOB
            + ")");
  }

  /** Vrai dès qu'une transaction attend un verrou. */
  private static void awaitLockWait() {
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() ->
            NotificationDatabase.count(
                    "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'")
                > 0);
  }

  @Test
  @DisplayName("SC-NOTIF-027 ligne 1 : Java validé puis Symfony : reçu présent, en minuscules")
  void javaThenSymfony() {
    String eventId = UUID.randomUUID().toString();
    assertCreated(create(json(body(eventId.toUpperCase(Locale.ROOT)))), 1);
    assertThat(receipts()).extracting(r -> r.get("event_id")).containsExactly(eventId);
    assertThatThrownBy(() -> NotifData.exec(receiptSql(eventId)))
        .hasMessageContaining("Duplicate entry");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-027 ligne 2 : Symfony validé puis Java (eventId en majuscules) : {created:0}")
  void symfonyThenJava() throws SQLException {
    String eventId = UUID.randomUUID().toString();
    try (Connection c = NotificationDatabase.rootConnection();
        Statement s = c.createStatement()) {
      symfonyNotifies(s, eventId);
    }
    assertCreated(create(json(body(eventId.toUpperCase(Locale.ROOT)))), 0);
    assertThat(notifications()).hasSize(1);
    assertThat(deliveries()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-027 ligne 3 : Symfony en cours, Java attend puis {created:0}")
  void symfonyInProgressThenCommits() throws Exception {
    String eventId = UUID.randomUUID().toString();
    try (Connection c = NotificationDatabase.rootConnection();
        Statement s = c.createStatement()) {
      c.setAutoCommit(false);
      symfonyNotifies(s, eventId);
      CompletableFuture<Response> java =
          CompletableFuture.supplyAsync(() -> create(json(body(eventId))));
      assertThatThrownBy(() -> java.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
      c.commit();
      assertCreated(java.get(20, TimeUnit.SECONDS), 0);
    }
    assertThat(notifications()).hasSize(1);
    assertThat(deliveries()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-027 ligne 4 : le premier annule, son reçu disparaît, Java crée")
  void symfonyRollsBack() throws Exception {
    String eventId = UUID.randomUUID().toString();
    try (Connection c = NotificationDatabase.rootConnection();
        Statement s = c.createStatement()) {
      c.setAutoCommit(false);
      symfonyNotifies(s, eventId);
      CompletableFuture<Response> java =
          CompletableFuture.supplyAsync(() -> create(json(body(eventId))));
      assertThatThrownBy(() -> java.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
      c.rollback();
      assertCreated(java.get(20, TimeUnit.SECONDS), 1);
    }
    assertThat(notifications()).extracting(r -> r.get("message")).containsExactly("Salut /é");
    assertThat(deliveries()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-027 ligne 5 : Java en cours (retenu après son reçu), Symfony attend puis 1062")
  void javaInProgress() throws Exception {
    String eventId = UUID.randomUUID().toString();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try (Connection hold = NotificationDatabase.rootConnection();
        Statement lock = hold.createStatement()) {
      // Le destinataire verrouillé retient Java à la clé étrangère de l'insertion.
      hold.setAutoCommit(false);
      lock.execute("SELECT id FROM taskora.`user` WHERE id = " + BOB + " FOR UPDATE");
      Future<Response> java = pool.submit(() -> create(json(body(eventId))));
      awaitLockWait();
      Future<?> symfony = pool.submit(() -> NotifData.exec(receiptSql(eventId)));
      assertThatThrownBy(() -> symfony.get(1, TimeUnit.SECONDS))
          .isInstanceOf(TimeoutException.class);
      hold.rollback();
      assertCreated(java.get(20, TimeUnit.SECONDS), 1);
      assertThatThrownBy(() -> symfony.get(20, TimeUnit.SECONDS))
          .hasStackTraceContaining("Duplicate entry");
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-027 ligne 6 : réponse perdue et 20 livraisons simultanées : une création, 19 fois"
          + " {created:0}")
  void twentyConcurrentDeliveries() throws Exception {
    Map<String, Object> body = requested(BOB, CARLA);
    String payload = json(body);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(20);
    try {
      List<Future<Response>> calls = new ArrayList<>();
      for (int i = 0; i < 20; i++) {
        calls.add(
            pool.submit(() -> {
              start.await();
              return create(payload);
            }));
      }
      start.countDown();
      List<String> answers = new ArrayList<>();
      for (Future<Response> call : calls) {
        Response r = call.get(60, TimeUnit.SECONDS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        answers.add(r.asString());
      }
      assertThat(answers).filteredOn("{\"created\":2}"::equals).hasSize(1);
      assertThat(answers).filteredOn("{\"created\":0}"::equals).hasSize(19);
    } finally {
      pool.shutdownNow();
    }
    assertThat(notifications()).hasSize(2);
    assertThat(deliveries()).hasSize(2);
    assertThat(receipts()).hasSize(1);
  }
}
