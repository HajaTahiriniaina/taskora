package com.taskora.board.config;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.taskora.board.BoardServiceApplication;
import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.TokenVectors;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * SC-NOTIF-037 (critique), lot R6 — {@code NOTIFICATION_INTERNAL_URL} et {@code
 * INTERNAL_SECRET_BOARD_TO_NOTIFICATION} obligatoires : absente, vide ou blanche, board refuse de
 * démarrer en nommant la variable ; secret d'au moins 32 caractères, différent des autres ; aucune
 * valeur dans le message. Les anciennes variables de Symfony sont sans effet. Les variables sont
 * données par leur nom : aucun nom de propriété {@code board.*} n'est imposé.
 */
class NotificationEndpointConfigIT {
  private static final String URL = "NOTIFICATION_INTERNAL_URL";
  private static final String SECRET = "INTERNAL_SECRET_BOARD_TO_NOTIFICATION";
  private static final String IDENTITY_TO_BOARD = "test-identity-to-board-0123456789abcdef0123";
  private static final String OLD = "test-board-to-symfony-fedcba9876543210fedc";
  private static final String ATTACHMENT = "test-board-to-attachment-99887766554433221100";
  private static final String VALID = "test-board-to-notification-00112233445566778899";

  private static Map<String, Object> base() {
    Map<String, Object> values = new LinkedHashMap<>();
    DynamicPropertyRegistry registry =
        (String name, Supplier<Object> value) -> values.put(name, value.get());
    BoardDatabase.register(registry);
    values.put("board.jwt.public-key-path", TokenVectors.shared().publicPem().toString());
    values.put("board.internal.identity-to-board-secret", IDENTITY_TO_BOARD);
    values.put("board.outbox.relay.enabled", "false");
    values.put("board.purge.enabled", "false");
    values.put("server.port", "0");
    values.put("management.server.port", "0");
    values.put("STORAGE_INTERNAL_URL", "http://web:8088");
    values.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", ATTACHMENT);
    return values;
  }

  /** Une valeur {@code null} : la variable n'est pas définie. */
  private static Map<String, Object> with(String url, String secret) {
    Map<String, Object> values = base();
    if (url != null) {
      values.put(URL, url);
    }
    if (secret != null) {
      values.put(SECRET, secret);
    }
    return values;
  }

  private static ConfigurableApplicationContext start(Map<String, Object> values) {
    String[] args =
        values.entrySet().stream()
            .map(e -> "--" + e.getKey() + "=" + e.getValue())
            .toArray(String[]::new);
    return new SpringApplication(BoardServiceApplication.class).run(args);
  }

  private static String refusal(Map<String, Object> values) {
    ConfigurableApplicationContext[] started = new ConfigurableApplicationContext[1];
    Throwable failure = catchThrowable(() -> started[0] = start(values));
    if (started[0] != null) {
      started[0].close();
    }
    assertThat(failure).as("board doit refuser de démarrer").isNotNull();
    List<String> messages = new ArrayList<>();
    for (Throwable t = failure; t != null; t = t.getCause()) {
      messages.add(String.valueOf(t.getMessage()));
    }
    return String.join("\n", messages);
  }

  private static void assertNoValue(String message, String secret) {
    assertThat(message)
        .doesNotContain(IDENTITY_TO_BOARD)
        .doesNotContain(ATTACHMENT)
        .doesNotContain(VALID);
    if (secret != null && !secret.isBlank()) {
      assertThat(message).doesNotContain(secret);
    }
  }

  @ParameterizedTest(name = "[{index}] \"{0}\"")
  @NullSource
  @ValueSource(strings = {"", "   "})
  @DisplayName("SC-NOTIF-037 adresse absente, vide ou blanche : refus qui nomme la variable")
  void urlRequired(String url) {
    String message = refusal(with(url, VALID));
    assertThat(message).contains(URL);
    assertNoValue(message, null);
  }

  @ParameterizedTest(name = "[{index}] \"{0}\"")
  @NullSource
  @ValueSource(strings = {"", "   "})
  @DisplayName("SC-NOTIF-037 secret absent, vide ou blanc : refus qui nomme la variable")
  void secretRequired(String secret) {
    String message = refusal(with("http://web:8088", secret));
    assertThat(message).contains(SECRET);
    assertNoValue(message, secret);
  }

  @Test
  @DisplayName("SC-NOTIF-037 aucune des deux variables : refus de démarrer, sans valeur")
  void bothRequired() {
    String message = refusal(with(null, null));
    assertThat(message).containsAnyOf(URL, SECRET);
    assertNoValue(message, null);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "31 caractères,court-0123456789012345678901234",
    "égal au secret identity,test-identity-to-board-0123456789abcdef0123",
    "égal au secret attachment,test-board-to-attachment-99887766554433221100"
  })
  @DisplayName("SC-NOTIF-037 secret court ou égal à un autre : refus de démarrer, sans valeur")
  void weakSecret(String name, String secret) {
    String message = refusal(with("http://web:8088", secret));
    assertThat(message).contains(SECRET);
    assertThat(message).doesNotContain(secret);
  }

  @Test
  @DisplayName("SC-NOTIF-037 témoin : les deux variables valides, board démarre")
  void validConfiguration() {
    start(with("http://web:8088", VALID)).close();
  }

  @ParameterizedTest(name = "ancien secret = \"{0}\"")
  @ValueSource(
      strings = {
        "",
        "court",
        "test-identity-to-board-0123456789abcdef0123",
        "test-board-to-notification-00112233445566778899",
        "test-board-to-attachment-99887766554433221100",
        "test-board-to-symfony-fedcba9876543210fedc"
      })
  @DisplayName(
      "SC-NOTIF-037 (R6) anciennes variables de Symfony présentes : sans effet ; le message PENDING"
          + " écrit avant la recréation est livré à l'adresse fixe, rien à l'ancienne")
  void oldVariablesHaveNoEffect(String old) {
    WireMockServer fixed = new WireMockServer(wireMockConfig().dynamicPort());
    WireMockServer former = new WireMockServer(wireMockConfig().dynamicPort());
    fixed.start();
    former.start();
    try {
      fixed.stubFor(
          post(anyUrl()).willReturn(aResponse().withStatus(200).withBody("{\"created\":1}")));
      Map<String, Object> values = with(fixed.baseUrl(), VALID);
      values.put("SYMFONY_INTERNAL_URL", former.baseUrl());
      values.put("INTERNAL_SECRET_BOARD_TO_SYMFONY", old);
      try (ConfigurableApplicationContext context = start(values)) {
        BoardDatabase.rootExecute("DELETE FROM board.outbox_message");
        String eventId = UUID.randomUUID().toString();
        LocalDateTime before = LocalDateTime.of(2020, 1, 1, 0, 0);
        BoardDatabase.rootExecute(
            "INSERT INTO board.outbox_message (event_id, type, destination, aggregate_id, payload,"
                + " occurred_at, available_at, status, attempts) VALUES (?, 'NotificationRequested',"
                + " 'symfony-notifications', 101, ?, ?, ?, 'PENDING', 0)",
            eventId,
            "{\"eventId\":\"" + eventId + "\"}",
            before,
            before);

        context.getBean(DeliverPendingMessagesUseCase.class).deliverDue(10);

        assertThat(fixed.findAll(anyRequestedFor(anyUrl())))
            .singleElement()
            .satisfies(r -> {
              assertThat(r.getUrl()).isEqualTo("/internal/notifications");
              assertThat(r.getHeader("X-Internal-Secret")).isEqualTo(VALID);
              assertThat(r.getBodyAsString()).contains(eventId);
            });
        assertThat(former.findAll(anyRequestedFor(anyUrl()))).isEmpty();
        assertThat(
                BoardDatabase.query(
                        "SELECT status FROM board.outbox_message WHERE event_id = ?", eventId)
                    .getFirst()
                    .get("status"))
            .isEqualTo("DELIVERED");
      } finally {
        BoardDatabase.rootExecute("DELETE FROM board.outbox_message");
      }
    } finally {
      fixed.stop();
      former.stop();
    }
  }

  @Test
  @DisplayName("SC-NOTIF-037 application.yml déclare les deux variables, vides par défaut")
  void applicationYml() throws IOException {
    String yml = Files.readString(Path.of("src/main/resources/application.yml"));
    assertThat(yml)
        .contains("${NOTIFICATION_INTERNAL_URL:}")
        .contains("${INTERNAL_SECRET_BOARD_TO_NOTIFICATION:}")
        .doesNotContain("${SYMFONY_INTERNAL_URL")
        .doesNotContain("${INTERNAL_SECRET_BOARD_TO_SYMFONY");
  }
}
