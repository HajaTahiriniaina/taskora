package com.taskora.board.adapter.out.messaging;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.StorageReleaseStub;
import com.taskora.board.support.SymfonyStub;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-TRASH-019 (m2) — bail de l'outbox : un relais B qui reprend un message dont le bail du relais
 * A a expiré est le seul à le marquer ; la réponse tardive de A (200, 503) est abandonnée en
 * silence (0 ligne mise à jour), {@code attempts} n'est incrémenté que par le détenteur du bail, le
 * journal ne contient aucune erreur. Les messages {@code symfony-storage} sont livrés par le même
 * relais que les notifications.
 */
@ExtendWith(OutputCaptureExtension.class)
class OutboxLeaseIT extends ApiTestBase {
  private static final String SCENARIO = "lease";

  private DeliverPendingMessagesUseCase relay() {
    return bean(DeliverPendingMessagesUseCase.class);
  }

  private static LocalDateTime utc(Instant i) {
    return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
  }

  /** Message {@code StorageKeysReleased} dû maintenant ; rend son {@code event_id}. */
  private static String insertStorageMessage() {
    String eventId = UUID.randomUUID().toString();
    String payload =
        "{\"eventId\":\""
            + eventId
            + "\","
            + "\"keys\":[\"2026/12/52a00000000000000000000000000001.png\"]}";
    BoardDatabase.rootExecute(
        "INSERT INTO board.outbox_message (event_id, type, destination, aggregate_id, payload,"
            + " occurred_at, available_at, status, attempts) VALUES (?, 'StorageKeysReleased',"
            + " 'symfony-storage', 101, ?, ?, ?, 'PENDING', 0)",
        eventId,
        payload,
        utc(Fixture.NOW),
        utc(Fixture.NOW));
    return eventId;
  }

  private static Map<String, Object> message(String eventId) {
    return BoardDatabase.query("SELECT * FROM board.outbox_message WHERE event_id = ?", eventId)
        .getFirst();
  }

  /** 1re requête : réponse après {@code delayMs} ; 2e et suivantes : immédiates, 200 conforme. */
  private static void slowFirstThenFast(int firstStatus, String firstBody, int delayMs) {
    SymfonyStub.server().resetMappings();
    SymfonyStub.server()
        .stubFor(
            com.github.tomakehurst.wiremock.client.WireMock.post(
                    urlEqualTo(StorageReleaseStub.RELEASE))
                .inScenario(SCENARIO)
                .whenScenarioStateIs(Scenario.STARTED)
                .willSetStateTo("later")
                .willReturn(
                    aResponse()
                        .withStatus(firstStatus)
                        .withHeader("Content-Type", "application/json")
                        .withBody(firstBody)
                        .withFixedDelay(delayMs)));
    SymfonyStub.server()
        .stubFor(
            com.github.tomakehurst.wiremock.client.WireMock.post(
                    urlEqualTo(StorageReleaseStub.RELEASE))
                .inScenario(SCENARIO)
                .whenScenarioStateIs("later")
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"released\":1,\"skipped\":0}")));
  }

  private void takeOverScenario(int firstStatus, String firstBody, CapturedOutput output)
      throws Exception {
    String eventId = insertStorageMessage();
    slowFirstThenFast(firstStatus, firstBody, 2_500);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<Integer> a = pool.submit(() -> relay().deliverDue(50)); // relais A, réponse lente
      await().atMost(Duration.ofSeconds(20)).until(() -> StorageReleaseStub.requests().size() == 1);
      Map<String, Object> reserved = message(eventId);
      assertThat(reserved.get("status")).isEqualTo("PENDING");
      assertThat((LocalDateTime) reserved.get("available_at"))
          .as("bail pris : available_at repoussée")
          .isAfter(utc(Fixture.NOW));

      CLOCK.advance(Duration.ofSeconds(31)); // le bail de A expire
      assertThat(relay().deliverDue(50)).as("relais B").isEqualTo(1);
      Map<String, Object> afterB = message(eventId);
      assertThat(afterB.get("status")).isEqualTo("DELIVERED");
      assertThat(((Number) afterB.get("attempts")).intValue()).isEqualTo(1);
      LocalDateTime deliveredByB = (LocalDateTime) afterB.get("delivered_at");
      assertThat(deliveredByB).isEqualTo(utc(Fixture.NOW.plusSeconds(31)));

      a.get(30, TimeUnit.SECONDS); // la réponse tardive de A arrive : sans effet
    } finally {
      pool.shutdownNow();
    }
    Map<String, Object> last = message(eventId);
    assertThat(last.get("status")).isEqualTo("DELIVERED");
    assertThat(((Number) last.get("attempts")).intValue())
        .as("attempts : détenteur du bail seulement")
        .isEqualTo(1);
    assertThat((LocalDateTime) last.get("delivered_at"))
        .as("delivered_at écrit par B, jamais par A")
        .isEqualTo(utc(Fixture.NOW.plusSeconds(31)));
    assertThat(last.get("last_error")).isNull();
    assertThat(StorageReleaseStub.requests()).hasSize(2);
    assertThat(output.getAll()).doesNotContain(" ERROR ").doesNotContain("2026/12/52a");
  }

  @Test
  @DisplayName(
      "SC-TRASH-019 — A lent (200 tardif), bail expiré, B livre : DELIVERED une fois, delivered_at de B, attempts=1, aucune erreur au journal")
  void lateSuccessOfExpiredHolderIsDropped(CapturedOutput output) throws Exception {
    takeOverScenario(200, "{\"released\":1,\"skipped\":0}", output);
  }

  @Test
  @DisplayName(
      "SC-TRASH-019 — A lent (503 tardif), bail expiré, B livre : l'échec tardif de A ne replanifie ni ne marque rien")
  void lateFailureOfExpiredHolderIsDropped(CapturedOutput output) throws Exception {
    takeOverScenario(503, "{\"error\":\"Indisponible\"}", output);
  }

  @Test
  @DisplayName(
      "SC-TRASH-019 — A lent (401 tardif), bail expiré, B livre : un refus tardif de A ne passe pas le message en FAILED")
  void lateRefusalOfExpiredHolderIsDropped(CapturedOutput output) throws Exception {
    takeOverScenario(401, "{\"error\":\"Secret interne invalide.\"}", output);
  }

  @Test
  @DisplayName(
      "SC-TRASH-019 — bail encore valide : un second relais simultané ne reprend pas le message (une seule requête)")
  void validLeaseBlocksSecondRelay() throws Exception {
    String eventId = insertStorageMessage();
    slowFirstThenFast(200, "{\"released\":1,\"skipped\":0}", 2_000);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<Integer> a = pool.submit(() -> relay().deliverDue(50));
      await().atMost(Duration.ofSeconds(20)).until(() -> StorageReleaseStub.requests().size() == 1);
      CLOCK.advance(Duration.ofSeconds(10)); // bail de 30 s encore valide
      assertThat(relay().deliverDue(50)).isZero();
      a.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
    assertThat(StorageReleaseStub.requests()).hasSize(1);
    Map<String, Object> m = message(eventId);
    assertThat(m.get("status")).isEqualTo("DELIVERED");
    assertThat(((Number) m.get("attempts")).intValue()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-019 — le relais livre un message symfony-storage : POST /internal/storage/release avec X-Internal-Secret et la charge telle quelle, puis DELIVERED")
  void storageMessageDelivered() {
    String eventId = insertStorageMessage();
    StorageReleaseStub.ok(1, 0);
    assertThat(relay().deliverDue(50)).isEqualTo(1);
    List<com.github.tomakehurst.wiremock.verification.LoggedRequest> requests =
        StorageReleaseStub.requests();
    assertThat(requests).hasSize(1);
    assertThat(requests.getFirst().getHeader("X-Internal-Secret"))
        .isEqualTo(BOARD_TO_ATTACHMENT_SECRET);
    assertThat(json(requests.getFirst().getBodyAsString()).get("eventId").asString())
        .isEqualTo(eventId);
    Map<String, Object> m = message(eventId);
    assertThat(m.get("status")).isEqualTo("DELIVERED");
    assertThat(((Number) m.get("attempts")).intValue()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-019 — Symfony indisponible (503) : le message reste PENDING, attempts=1, replanifié ; une fois Symfony rétabli et le délai passé, il est livré")
  void retryableFailureThenSuccess() {
    String eventId = insertStorageMessage();
    StorageReleaseStub.raw(503, "{\"error\":\"Indisponible\"}", 0);
    assertThat(relay().deliverDue(50)).isEqualTo(1);
    Map<String, Object> m = message(eventId);
    assertThat(m.get("status")).isEqualTo("PENDING");
    assertThat(((Number) m.get("attempts")).intValue()).isEqualTo(1);
    assertThat(m.get("last_error")).isNotNull();
    assertThat(relay().deliverDue(50)).as("pas encore dû").isZero();
    StorageReleaseStub.ok(1, 0);
    CLOCK.advance(Duration.ofMinutes(6));
    assertThat(relay().deliverDue(50)).isEqualTo(1);
    assertThat(message(eventId).get("status")).isEqualTo("DELIVERED");
  }
}
