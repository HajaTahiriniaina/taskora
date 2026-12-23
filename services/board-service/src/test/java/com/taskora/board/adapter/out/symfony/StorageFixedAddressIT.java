package com.taskora.board.adapter.out.symfony;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.application.port.out.DeliveryOutcome;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.application.port.out.StorageReleasePort;
import com.taskora.board.application.port.out.ThumbnailPort;
import com.taskora.board.domain.model.StoredObject;
import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.SymfonyStub;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-067 — avec {@code STORAGE_INTERNAL_URL} et {@code INTERNAL_SECRET_BOARD_TO_ATTACHMENT},
 * inspection, miniature et libération vont à l'adresse fixe avec le nouveau secret seulement ; les
 * notifications gardent leur propre adresse et leur propre secret. Le message de libération est
 * inséré comme avant la recréation (destination {@code symfony-storage}).
 */
class StorageFixedAddressIT extends ApiTestBase {
  private static final String STORAGE_SECRET = "test-board-to-attachment-" + random();
  private static final String NOTIFICATION_SECRET = "test-board-to-notification-" + random();
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef.png";
  private static final String THUMB = "2026/12/fedcba9876543210fedcba9876543210/thumb.webp";
  private static final WireMockServer STORAGE = start();
  private static final WireMockServer NOTIFICATION = start();

  private static String random() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  private static WireMockServer start() {
    WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
    server.start();
    return server;
  }

  @DynamicPropertySource
  static void addresses(DynamicPropertyRegistry r) {
    r.add("STORAGE_INTERNAL_URL", STORAGE::baseUrl);
    r.add("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", () -> STORAGE_SECRET);
    r.add("NOTIFICATION_INTERNAL_URL", NOTIFICATION::baseUrl);
    r.add("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", () -> NOTIFICATION_SECRET);
  }

  @BeforeEach
  void resetServers() {
    STORAGE.resetAll();
    NOTIFICATION.resetAll();
    NOTIFICATION.stubFor(
        WireMock.post(anyUrl())
            .willReturn(aResponse().withStatus(200).withBody("{\"created\":1}")));
    answer("/internal/storage/inspect", "{\"objects\":{\"" + KEY + "\":null}}");
    answer("/internal/storage/release", "{\"released\":1,\"skipped\":0}");
    STORAGE.stubFor(
        WireMock.post(urlPathMatching("/internal/attachments/[0-9]+/thumbnail"))
            .willReturn(aResponse().withStatus(200).withBody("{\"thumbKey\":\"" + THUMB + "\"}")));
  }

  private static void answer(String path, String body) {
    STORAGE.stubFor(
        WireMock.post(urlEqualTo(path))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)));
  }

  private static List<LoggedRequest> received(WireMockServer server) {
    return server.findAll(anyRequestedFor(anyUrl()));
  }

  /** Une seule requête, au chemin attendu, avec le nouveau secret et lui seul. */
  private static void assertOnlyFixed(String path) {
    assertThat(received(STORAGE))
        .singleElement()
        .satisfies(request -> {
          assertThat(request.getMethod().getName()).isEqualTo("POST");
          assertThat(request.getUrl()).isEqualTo(path);
          assertThat(request.header("X-Internal-Secret").values()).containsExactly(STORAGE_SECRET);
          assertThat(request.getHeaders().all().toString())
              .doesNotContain(BOARD_TO_SYMFONY_SECRET)
              .doesNotContain(NOTIFICATION_SECRET);
        });
    assertThat(received(SymfonyStub.server())).isEmpty();
    assertThat(received(NOTIFICATION)).isEmpty();
  }

  private static String pending(String type, String destination, String payloadTail) {
    String eventId = UUID.randomUUID().toString();
    LocalDateTime now = LocalDateTime.ofInstant(Fixture.NOW, ZoneOffset.UTC);
    BoardDatabase.rootExecute(
        "INSERT INTO board.outbox_message (event_id, type, destination, aggregate_id, payload,"
            + " occurred_at, available_at, status, attempts) VALUES (?, ?, ?, 101, ?, ?, ?,"
            + " 'PENDING', 0)",
        eventId,
        type,
        destination,
        "{\"eventId\":\"" + eventId + "\"" + payloadTail + "}",
        now,
        now);
    return eventId;
  }

  private static String pendingRelease() {
    return pending("StorageKeysReleased", "symfony-storage", ",\"keys\":[\"" + KEY + "\"]");
  }

  private static Object status(String eventId) {
    return BoardDatabase.query(
            "SELECT status FROM board.outbox_message WHERE event_id = ?", eventId)
        .getFirst()
        .get("status");
  }

  @Test
  @DisplayName("SC-ATTACH-067 inspection : adresse fixe, nouveau secret seul")
  void inspection() {
    var objects = bean(StorageInspectionPort.class).inspect(List.of(KEY));

    assertThat(objects).containsOnlyKeys(KEY);
    assertThat(objects.get(KEY)).isEqualTo(java.util.Optional.<StoredObject>empty());
    assertOnlyFixed("/internal/storage/inspect");
  }

  @Test
  @DisplayName("SC-ATTACH-067 miniature : adresse fixe, nouveau secret seul")
  void thumbnail() {
    assertThat(bean(ThumbnailPort.class).ensureThumbnail(1)).contains(THUMB);
    assertOnlyFixed("/internal/attachments/1/thumbnail");
  }

  @Test
  @DisplayName("SC-ATTACH-067 libération : adresse fixe, nouveau secret seul")
  void release() {
    assertThat(bean(StorageReleasePort.class).release("{\"keys\":[\"" + KEY + "\"]}"))
        .isEqualTo(DeliveryOutcome.DELIVERED);
    assertOnlyFixed("/internal/storage/release");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-067 message symfony-storage écrit avant la recréation : livré à l'adresse fixe")
  void deliversPendingRelease() {
    String eventId = pendingRelease();

    bean(DeliverPendingMessagesUseCase.class).deliverDue(10);

    assertOnlyFixed("/internal/storage/release");
    assertThat(received(STORAGE).getFirst().getBodyAsString()).contains(eventId).contains(KEY);
    assertThat(status(eventId)).isEqualTo("DELIVERED");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-067 404 de l'adresse fixe (amont absent) : rejouable, aucun message perdu")
  void notFoundIsRetryable() {
    STORAGE.resetAll();
    STORAGE.stubFor(WireMock.post(anyUrl()).willReturn(aResponse().withStatus(404)));
    String eventId = pendingRelease();

    bean(DeliverPendingMessagesUseCase.class).deliverDue(10);

    assertThat(received(STORAGE)).hasSize(1);
    assertThat(status(eventId)).isEqualTo("PENDING");
  }

  @Test
  @DisplayName("SC-ATTACH-067 les notifications gardent leur propre adresse et leur propre secret")
  void notificationsUnchanged() {
    String eventId = pending("NotificationRequested", "symfony-notifications", "");

    bean(DeliverPendingMessagesUseCase.class).deliverDue(10);

    assertThat(received(NOTIFICATION))
        .singleElement()
        .satisfies(request -> {
          assertThat(request.getUrl()).isEqualTo("/internal/notifications");
          assertThat(request.header("X-Internal-Secret").values())
              .containsExactly(NOTIFICATION_SECRET);
        });
    assertThat(received(STORAGE)).isEmpty();
    assertThat(received(SymfonyStub.server())).isEmpty();
    assertThat(status(eventId)).isEqualTo("DELIVERED");
  }
}
