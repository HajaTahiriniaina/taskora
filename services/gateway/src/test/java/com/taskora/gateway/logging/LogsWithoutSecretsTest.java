package com.taskora.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-011 — journaux sans secret (G-ADR-6 point 6) : ni Authorization, ni corps, ni chaîne de
 * requête, ni e-mail, ni valeur d'en-tête supprimé, y compris dans les traces d'erreur ; une ligne
 * d'accès « méthode chemin statut famille durée » par requête ; wiretap Netty/Reactor désactivé.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LogsWithoutSecretsTest {
  private static final GatewayFixture FIX =
      GatewayFixture.create(Map.of("BOARD_T2_UPSTREAM", "127.0.0.1:" + closedPort()));

  private static String closedPort() {
    try (ServerSocket s = new ServerSocket(0)) {
      return String.valueOf(s.getLocalPort());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  private static boolean accessLine(List<ILoggingEvent> events, String regex) {
    Pattern p = Pattern.compile(regex);
    return events.stream().anyMatch(e -> p.matcher(e.getFormattedMessage()).find());
  }

  @Test
  @DisplayName("SC-GW-011 — aucune valeur sensible (jeton, corps, requête, e-mail, en-têtes supprimés) dans les journaux, succès comme erreurs")
  void logsNeverContainSecrets() {
    FIX.resetAll();
    String validToken = FIX.tokens.valid("jane.doe@example.test");
    String forgedToken = FIX.tokens.badSignature("jane.doe@example.test");
    byte[] loginBody =
        "{\"email\":\"jane.doe@example.test\",\"password\":\"BODYSECRET321\"}"
            .getBytes(StandardCharsets.UTF_8);

    try (LogCapture logs = new LogCapture()) {
      // succès relayé, avec requête, jeton et en-têtes d'identité forgés
      RawHttp.send(
          port,
          "GET",
          "/api/boards?email=jane.doe%40example.test&token=QUERYSECRET123",
          "Authorization: Bearer " + validToken,
          "X-Internal-Secret: INTERNALSECRET456",
          "X-User-Id: ATTACKERID789",
          "X-Forwarded-User: ATTACKERUSER790");
      // connexion avec e-mail et mot de passe dans le corps
      RawHttp.send(
          port,
          "POST",
          "/api/auth/login",
          loginBody,
          "Content-Type: application/json",
          "X-Internal-Secret: INTERNALSECRET456");
      // jeton falsifié et jeton absent : 401 sans appel amont
      RawHttp.send(port, "GET", "/api/boards?token=QUERYSECRET123", "Authorization: Bearer " + forgedToken);
      RawHttp.send(port, "GET", "/api/me?email=jane.doe%40example.test");
      // amont refusé : 502 avec trace côté serveur
      RawHttp.send(
          port,
          "POST",
          "/api/cards/1",
          loginBody,
          "Authorization: Bearer " + validToken,
          "X-User-Id: ATTACKERID789");

      await().atMost(Duration.ofSeconds(10))
          .untilAsserted(
              () -> {
                assertThat(accessLine(logs.events(), "POST /api/cards/1 502")).isTrue();
                assertThat(accessLine(logs.events(), "GET /api/me 401")).isTrue();
              });

      String all = logs.all();
      assertThat(all)
          .doesNotContain(validToken)
          .doesNotContain(forgedToken)
          .doesNotContain(validToken.split("\\.")[1])
          .doesNotContain("Bearer ")
          .doesNotContain("BODYSECRET321")
          .doesNotContain("QUERYSECRET123")
          .doesNotContain("INTERNALSECRET456")
          .doesNotContain("ATTACKERID789")
          .doesNotContain("ATTACKERUSER790")
          .doesNotContain("jane.doe")
          .doesNotContain("example.test")
          .doesNotContain("%40")
          .doesNotContain("password=");
    }
  }

  @Test
  @DisplayName("SC-GW-011 — une ligne d'accès « méthode chemin statut famille durée » par requête, sans chaîne de requête")
  void oneAccessLinePerRequest() {
    FIX.resetAll();
    try (LogCapture logs = new LogCapture()) {
      RawHttp.send(
          port,
          "GET",
          "/api/boards?secret=1",
          "Authorization: Bearer " + FIX.tokens.valid("camille@exemple.fr"));

      await().atMost(Duration.ofSeconds(10))
          .untilAsserted(
              () ->
                  assertThat(accessLine(logs.events(), "GET /api/boards 200 BOARD_T1\\b.*\\d"))
                      .as("ligne d'accès : méthode chemin statut famille durée")
                      .isTrue());
      assertThat(logs.all()).doesNotContain("secret=1");
    }
  }

  @Test
  @DisplayName("SC-GW-011 — niveaux Netty et Reactor wiretap désactivés (aucune trace d'octets)")
  void wiretapIsDisabled() {
    for (String name :
        new String[] {
          "reactor.netty",
          "reactor.netty.http.client",
          "reactor.netty.http.server",
          "reactor.netty.http.client.HttpClient",
          "io.netty",
          "io.netty.handler.logging.LoggingHandler"
        }) {
      assertThat(LoggerFactory.getLogger(name).isDebugEnabled()).as(name).isFalse();
    }
  }
}
