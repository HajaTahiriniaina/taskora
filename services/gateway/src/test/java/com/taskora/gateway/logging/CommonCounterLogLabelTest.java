package com.taskora.gateway.logging;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-011, 026 (ordre de reprise R1) — un seul libellé au journal pour le compteur commun. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
class CommonCounterLogLabelTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    writeSwitch(FIX, "on");
    FIX.register(registry);
  }

  @LocalServerPort int port;

  /** Compteur commun au seuil : toute tentative qui en relève est ensuite refusée. */
  @BeforeEach
  void fillCommonCounter() {
    identityAnswers(FIX, 401);
    for (int i = 0; i < 10; i++) {
      login(port, credentials("u" + i + "é@example.test"));
    }
  }

  private static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.UTF_8);
  }

  static Stream<Arguments> commonCounterBodies() {
    return Stream.of(
        Arguments.of("non ASCII", credentials("Élodie@example.test")),
        Arguments.of("champ absent", bytes("{\"password\":\"mot-de-passe-de-test\"}")),
        Arguments.of("autre type", bytes("{\"email\":42}")),
        Arguments.of("JSON refusé", bytes("{\"email\":\"secret.person@example.test\"")),
        Arguments.of("corps vide", new byte[0]),
        Arguments.of(
            "au-delà de 64 Kio",
            credentials("secret.person" + "a".repeat(70_000) + "@example.test")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("commonCounterBodies")
  @DisplayName("SC-GW-026 — 429 du compteur commun : journal « email=#commun », sans e-mail")
  void refusalUsesTheCommonLabel(String name, byte[] body) {
    try (LogCapture logs = new LogCapture()) {
      assertThat(login(port, body).status()).isEqualTo(429);

      assertThat(logs.events())
          .filteredOn(e -> e.getFormattedMessage().contains("429"))
          .filteredOn(e -> !e.getLoggerName().endsWith(".access"))
          .extracting(ILoggingEvent::getFormattedMessage)
          .hasSize(1)
          .allMatch(m -> List.of(m.split(" ")).contains("email=#commun"), "email=#commun");
      assertThat(logs.all()).doesNotContain("secret.person").doesNotContain("Élodie");
    }
  }

  @Test
  @DisplayName("SC-GW-011 — 429 d'un e-mail ASCII : son empreinte, jamais « #commun » ni « #- »")
  void asciiRefusalKeepsItsFingerprint() {
    for (int i = 0; i < 10; i++) {
      login(port, credentials("secret.person@example.test"));
    }
    try (LogCapture logs = new LogCapture()) {
      assertThat(login(port, credentials("secret.person@example.test")).status()).isEqualTo(429);

      assertThat(logs.all())
          .containsPattern("email=#[0-9a-f]{12}(?![0-9a-f])")
          .doesNotContain("#commun")
          .doesNotContain("secret.person");
    }
  }
}
