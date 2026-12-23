package com.taskora.board.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.taskora.board.BoardServiceApplication;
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
 * SC-NOTIF-037 (critique) — {@code NOTIFICATION_INTERNAL_URL} et {@code
 * INTERNAL_SECRET_BOARD_TO_NOTIFICATION} : les deux ou aucune ; secret d'au moins 32 caractères,
 * différent des autres ; sinon refus de démarrer, sans valeur dans le message. Les variables sont
 * données par leur nom : aucun nom de propriété {@code board.*} n'est imposé.
 */
class NotificationEndpointConfigIT {
  private static final String URL = "NOTIFICATION_INTERNAL_URL";
  private static final String SECRET = "INTERNAL_SECRET_BOARD_TO_NOTIFICATION";
  private static final String IDENTITY_TO_BOARD = "test-identity-to-board-0123456789abcdef0123";
  private static final String BOARD_TO_SYMFONY = "test-board-to-symfony-fedcba9876543210fedc";
  private static final String VALID = "test-board-to-notification-00112233445566778899";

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
    return values;
  }

  private static ConfigurableApplicationContext start(String url, String secret) {
    Map<String, Object> values = base();
    values.put(URL, url);
    values.put(SECRET, secret);
    String[] args =
        values.entrySet().stream()
            .map(e -> "--" + e.getKey() + "=" + e.getValue())
            .toArray(String[]::new);
    return new SpringApplication(BoardServiceApplication.class).run(args);
  }

  private static String refusal(String url, String secret) {
    ConfigurableApplicationContext[] started = new ConfigurableApplicationContext[1];
    Throwable failure = catchThrowable(() -> started[0] = start(url, secret));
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
    assertThat(message).doesNotContain(IDENTITY_TO_BOARD).doesNotContain(BOARD_TO_SYMFONY);
    if (!secret.isEmpty()) {
      assertThat(message).doesNotContain(secret);
    }
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "adresse seule,http://web:8088,''",
    "secret seul,'',test-board-to-notification-00112233445566778899"
  })
  @DisplayName("SC-NOTIF-037 une seule des deux variables : refus de démarrer, sans valeur")
  void onlyOne(String name, String url, String secret) {
    String message = refusal(url, secret);
    assertThat(message).contains(url.isEmpty() ? URL : SECRET);
    assertNoValue(message, secret);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "31 caractères,court-0123456789012345678901234",
    "égal au secret identity,test-identity-to-board-0123456789abcdef0123",
    "égal au secret Symfony,test-board-to-symfony-fedcba9876543210fedc"
  })
  @DisplayName("SC-NOTIF-037 secret court ou égal à un autre : refus de démarrer, sans valeur")
  void weakSecret(String name, String secret) {
    String message = refusal("http://web:8088", secret);
    assertThat(message).contains(SECRET);
    assertThat(message).doesNotContain(secret);
  }

  @Test
  @DisplayName("SC-NOTIF-037 témoin : les deux variables valides, ou aucune, board démarre")
  void validConfigurations() {
    start("http://web:8088", VALID).close();
    start("", "").close();
  }

  @Test
  @DisplayName("SC-NOTIF-037 application.yml déclare les deux variables, vides par défaut")
  void applicationYml() throws IOException {
    String yml = Files.readString(Path.of("src/main/resources/application.yml"));
    assertThat(yml)
        .contains("${NOTIFICATION_INTERNAL_URL:}")
        .contains("${INTERNAL_SECRET_BOARD_TO_NOTIFICATION:}");
  }
}
