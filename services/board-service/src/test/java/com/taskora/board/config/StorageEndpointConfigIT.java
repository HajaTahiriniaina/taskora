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
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.application.port.out.StorageReleasePort;
import com.taskora.board.application.port.out.ThumbnailPort;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.TokenVectors;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * SC-ATTACH-067 (critique) — {@code STORAGE_INTERNAL_URL} et {@code
 * INTERNAL_SECRET_BOARD_TO_ATTACHMENT} : les deux ou aucune ; secret d'au moins 32 caractères,
 * différent des autres, celui de notification compris ; sinon refus de démarrer, sans valeur dans
 * le message. Les variables sont données par leur nom : aucun nom de propriété {@code board.*}
 * n'est imposé.
 */
class StorageEndpointConfigIT {
  private static final String URL = "STORAGE_INTERNAL_URL";
  private static final String SECRET = "INTERNAL_SECRET_BOARD_TO_ATTACHMENT";
  private static final String IDENTITY_TO_BOARD = "test-identity-to-board-0123456789abcdef0123";
  private static final String BOARD_TO_SYMFONY = "test-board-to-symfony-fedcba9876543210fedc";
  private static final String NOTIFICATION = "test-board-to-notification-00112233445566778899";
  private static final String VALID = "test-board-to-attachment-99887766554433221100";

  private static Map<String, Object> base() {
    Map<String, Object> values = new LinkedHashMap<>();
    DynamicPropertyRegistry registry =
        (String name, Supplier<Object> value) -> values.put(name, value.get());
    BoardDatabase.register(registry);
    values.put("board.jwt.public-key-path", TokenVectors.shared().publicPem().toString());
    values.put("board.internal.identity-to-board-secret", IDENTITY_TO_BOARD);
    values.put("board.internal.board-to-symfony-secret", BOARD_TO_SYMFONY);
    values.put("board.symfony.internal-url", "http://127.0.0.1:9");
    values.put("board.outbox.relay.enabled", "false");
    values.put("board.purge.enabled", "false");
    values.put("server.port", "0");
    values.put("management.server.port", "0");
    values.put("NOTIFICATION_INTERNAL_URL", "");
    values.put("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", "");
    return values;
  }

  private static ConfigurableApplicationContext start(Map<String, Object> values) {
    String[] args =
        values.entrySet().stream()
            .map(e -> "--" + e.getKey() + "=" + e.getValue())
            .toArray(String[]::new);
    return new SpringApplication(BoardServiceApplication.class).run(args);
  }

  private static Map<String, Object> with(String url, String secret) {
    Map<String, Object> values = base();
    values.put(URL, url);
    values.put(SECRET, secret);
    return values;
  }

  private static Map<String, Object> withNotification(Map<String, Object> values) {
    values.put("NOTIFICATION_INTERNAL_URL", "http://web:8088");
    values.put("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", NOTIFICATION);
    return values;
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
        .doesNotContain(BOARD_TO_SYMFONY)
        .doesNotContain(NOTIFICATION);
    if (!secret.isEmpty()) {
      assertThat(message).doesNotContain(secret);
    }
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "adresse seule,http://web:8088,''",
    "secret seul,'',test-board-to-attachment-99887766554433221100"
  })
  @DisplayName("SC-ATTACH-067 une seule des deux variables : refus de démarrer, sans valeur")
  void onlyOne(String name, String url, String secret) {
    String message = refusal(with(url, secret));
    assertThat(message).contains(url.isEmpty() ? URL : SECRET);
    assertNoValue(message, secret);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "31 caractères,court-0123456789012345678901234",
    "égal au secret identity,test-identity-to-board-0123456789abcdef0123",
    "égal au secret Symfony,test-board-to-symfony-fedcba9876543210fedc"
  })
  @DisplayName("SC-ATTACH-067 secret court ou égal à un autre : refus de démarrer, sans valeur")
  void weakSecret(String name, String secret) {
    String message = refusal(with("http://web:8088", secret));
    assertThat(message).contains(SECRET);
    assertNoValue(message, secret);
  }

  @Test
  @DisplayName("SC-ATTACH-067 secret égal à celui de notification : refus de démarrer, sans valeur")
  void sameAsNotificationSecret() {
    String message = refusal(withNotification(with("http://web:8088", NOTIFICATION)));
    assertThat(message).contains(SECRET);
    assertNoValue(message, NOTIFICATION);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-067 témoin : les deux variables valides, avec ou sans notification, board démarre")
  void validConfigurations() {
    start(with("http://web:8088", VALID)).close();
    start(withNotification(with("http://web:8088", VALID))).close();
  }

  @ParameterizedTest(name = "notification posée : {0}")
  @CsvSource({"false", "true"})
  @DisplayName(
      "SC-ATTACH-067 aucune des deux variables : inspection, miniature et libération vont à Symfony"
          + " avec l'ancien secret (inchangé)")
  void noneKeepsSymfony(boolean notification) {
    WireMockServer symfony = new WireMockServer(wireMockConfig().dynamicPort());
    symfony.start();
    try {
      symfony.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(404)));
      Map<String, Object> values = with("", "");
      values.put("board.symfony.internal-url", symfony.baseUrl());
      if (notification) {
        withNotification(values);
      }
      try (ConfigurableApplicationContext context = start(values)) {
        context.getBean(ThumbnailPort.class).ensureThumbnail(1);
        context.getBean(StorageReleasePort.class).release("{\"keys\":[\"a\"]}");
        catchThrowable(() -> context.getBean(StorageInspectionPort.class).inspect(List.of("a")));
      }
      assertThat(symfony.findAll(anyRequestedFor(anyUrl())))
          .extracting(r -> r.getUrl() + " " + r.getHeader("X-Internal-Secret"))
          .containsExactlyInAnyOrder(
              "/internal/attachments/1/thumbnail " + BOARD_TO_SYMFONY,
              "/internal/storage/release " + BOARD_TO_SYMFONY,
              "/internal/storage/inspect " + BOARD_TO_SYMFONY);
    } finally {
      symfony.stop();
    }
  }

  @Test
  @DisplayName("SC-ATTACH-067 application.yml déclare les deux variables, vides par défaut")
  void applicationYml() throws IOException {
    String yml = Files.readString(Path.of("src/main/resources/application.yml"));
    assertThat(yml)
        .contains("${STORAGE_INTERNAL_URL:}")
        .contains("${INTERNAL_SECRET_BOARD_TO_ATTACHMENT:}");
  }
}
