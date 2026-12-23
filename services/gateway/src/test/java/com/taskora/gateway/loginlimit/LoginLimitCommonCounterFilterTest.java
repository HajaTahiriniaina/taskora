package com.taskora.gateway.loginlimit;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.reachedIdentity;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-026 — compteur commun des e-mails non ASCII, vu par l'API publique. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
class LoginLimitCommonCounterFilterTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  /** Coupe puis réactive la limite : les compteurs, communs à toute la classe, repartent vides. */
  @BeforeEach
  void emptyCounters() {
    FIX.resetAll();
    identityAnswers(FIX, 401);
    writeSwitch(FIX, "off");
    awaitLimit(false);
    writeSwitch(FIX, "on");
    awaitLimit(true);
    FIX.resetAll();
    identityAnswers(FIX, 401);
  }

  private void awaitLimit(boolean active) {
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          String email = "u" + UUID.randomUUID() + "@example.test";
          for (int i = 0; i < 10; i++) {
            attempt(email);
          }
          assertThat(attempt(email)).isEqualTo(active ? 429 : 401);
        });
  }

  private int attempt(String email) {
    return login(port, credentials(email)).status();
  }

  /** E-mail dont tout caractère hors lettres, chiffres, « @ » et « . » est écrit en {@code \\u}. */
  private int attemptEscaped(String email) {
    StringBuilder json = new StringBuilder();
    email
        .chars()
        .forEach(c ->
            json.append(
                c < 0x80 && (Character.isLetterOrDigit(c) || c == '@' || c == '.')
                    ? String.valueOf((char) c)
                    : "\\u%04x".formatted(c)));
    return attempt(json.toString());
  }

  private void fillCommonCounter() {
    for (int i = 0; i < 10; i++) {
      assertThat(attempt("u" + i + "é@example.test")).isEqualTo(401);
    }
  }

  @Test
  @DisplayName(
      "SC-GW-026 — U+FE70, U+06DE, U+0365, contrôles, espaces finaux : 10 tentatives au total puis 429, identity non appelée")
  void variantsShareOneCounterThroughTheApi() {
    String[] raw = {
      "vic\uFE70tim@example.test",
      "vic\u06DEtim@example.test",
      "v\u0365ctim@example.test",
      "v\u00EDctim@example.test",
      "victim@example.test\u00A0"
    };
    String[] escaped = {
      "vic\u0001tim@example.test",
      "vic\u0000tim@example.test",
      "vic\u007Ftim@example.test",
      "victim@example.test\t",
      "vic\uFE70\uFE70tim@example.test"
    };
    for (String email : raw) {
      assertThat(attempt(email)).isEqualTo(401);
    }
    for (String email : escaped) {
      assertThat(attemptEscaped(email)).isEqualTo(401);
    }

    assertThat(attempt("vi\u06DEctim@example.test   ")).isEqualTo(429);
    assertThat(attemptEscaped("victim\u0002@example.test")).isEqualTo(429);
    assertThat(reachedIdentity(FIX)).isEqualTo(10);
  }

  @Test
  @DisplayName("SC-GW-026 — un e-mail écrit en \\u dans le JSON compte comme en clair")
  void escapedEmailCountsLikePlainText() {
    for (int i = 0; i < 5; i++) {
      assertThat(attempt("vic\uFE70tim@example.test")).isEqualTo(401);
      assertThat(attemptEscaped("vic\uFE70tim@example.test")).isEqualTo(401);
    }
    assertThat(attemptEscaped("vic\u06DEtim@example.test")).isEqualTo(429);

    for (int i = 0; i < 5; i++) {
      assertThat(attempt("victim@example.test")).isEqualTo(401);
      assertThat(attempt("\\u0076ictim\\u0040example.test")).isEqualTo(401);
    }
    assertThat(attempt("victim@example.test")).isEqualTo(429);
  }

  @Test
  @DisplayName(
      "SC-GW-026 — compteur commun plein : un e-mail ASCII légitime n'est pas bloqué par lui")
  void asciiEmailIsNotBlockedByTheCommonCounter() {
    fillCommonCounter();
    assertThat(attempt("é@example.test")).isEqualTo(429);

    for (int i = 0; i < 10; i++) {
      assertThat(attempt("camille@example.test")).as("tentative " + (i + 1)).isEqualTo(401);
    }
    assertThat(attempt("camille@example.test")).isEqualTo(429);
  }
}
