package com.taskora.board.adapter.out.messaging;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.application.port.out.StorageReleasePort;
import com.taskora.board.application.port.out.ThumbnailPort;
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
 * SC-NOTIF-037 — avec les deux variables, l'outbox livre à {@code NOTIFICATION_INTERNAL_URL} avec
 * le secret de notification seulement ; stockage et miniatures gardent leur adresse et leur secret.
 * Le message est inséré comme avant la recréation (destination {@code symfony-notifications}).
 */
class NotificationFixedAddressIT extends ApiTestBase {
  private static final String NEW_SECRET =
      "test-board-to-notification-" + UUID.randomUUID().toString().replace("-", "");
  private static final WireMockServer FIXED = start();

  private static WireMockServer start() {
    WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
    server.start();
    return server;
  }

  @DynamicPropertySource
  static void notificationAddress(DynamicPropertyRegistry r) {
    r.add("NOTIFICATION_INTERNAL_URL", FIXED::baseUrl);
    r.add("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", () -> NEW_SECRET);
  }

  @BeforeEach
  void resetFixed() {
    FIXED.resetAll();
    answer(200);
  }

  private static void answer(int status) {
    FIXED.stubFor(
        com.github.tomakehurst.wiremock.client.WireMock.post(anyUrl())
            .willReturn(aResponse().withStatus(status).withBody("{\"created\":1}")));
  }

  private static List<LoggedRequest> received(WireMockServer server) {
    return server.findAll(anyRequestedFor(anyUrl()));
  }

  private static String pendingBeforeRecreation() {
    String eventId = UUID.randomUUID().toString();
    LocalDateTime now = LocalDateTime.ofInstant(Fixture.NOW, ZoneOffset.UTC);
    BoardDatabase.rootExecute(
        "INSERT INTO board.outbox_message (event_id, type, destination, aggregate_id, payload,"
            + " occurred_at, available_at, status, attempts) VALUES (?, 'NotificationRequested',"
            + " 'symfony-notifications', 101, ?, ?, ?, 'PENDING', 0)",
        eventId,
        "{\"eventId\":\"" + eventId + "\"}",
        now,
        now);
    return eventId;
  }

  private static Object status(String eventId) {
    return BoardDatabase.query(
            "SELECT status FROM board.outbox_message WHERE event_id = ?", eventId)
        .getFirst()
        .get("status");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-037 message écrit avant la recréation livré à l'adresse fixe, nouveau secret seul ;"
          + " Symfony direct n'est pas appelé")
  void deliversToFixedAddress() {
    String eventId = pendingBeforeRecreation();

    bean(DeliverPendingMessagesUseCase.class).deliverDue(10);

    assertThat(received(FIXED))
        .singleElement()
        .satisfies(request -> {
          assertThat(request.getUrl()).isEqualTo("/internal/notifications");
          assertThat(request.getMethod().getName()).isEqualTo("POST");
          assertThat(request.getHeader("X-Internal-Secret")).isEqualTo(NEW_SECRET);
          assertThat(request.getBodyAsString()).contains(eventId);
          assertThat(request.getHeaders().all().toString())
              .doesNotContain(BOARD_TO_SYMFONY_SECRET)
              .doesNotContain(BOARD_TO_ATTACHMENT_SECRET);
        });
    assertThat(SymfonyStub.notifications()).isEmpty();
    assertThat(status(eventId)).isEqualTo("DELIVERED");
  }

  @Test
  @DisplayName("SC-NOTIF-037 404 de l'adresse fixe (amont absent) : rejouable, aucun message perdu")
  void notFoundIsRetryable() {
    answer(404);
    String eventId = pendingBeforeRecreation();

    bean(DeliverPendingMessagesUseCase.class).deliverDue(10);

    assertThat(received(FIXED)).hasSize(1);
    assertThat(status(eventId)).isEqualTo("PENDING");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-037 stockage et miniatures : leur adresse et leur secret, rien à l'adresse de"
          + " notification")
  void storageAndThumbnailsUnchanged() {
    bean(ThumbnailPort.class).ensureThumbnail(1);
    bean(StorageReleasePort.class).release("{\"keys\":[\"a\"]}");
    try {
      bean(StorageInspectionPort.class).inspect(List.of("a"));
    } catch (RuntimeException ignored) {
      // Symfony simulé répond 404 : seule la requête envoyée est vérifiée.
    }

    assertThat(received(SymfonyStub.server()))
        .hasSize(3)
        .allSatisfy(r ->
            assertThat(r.getHeader("X-Internal-Secret")).isEqualTo(BOARD_TO_ATTACHMENT_SECRET));
    assertThat(received(FIXED)).isEmpty();
  }
}
