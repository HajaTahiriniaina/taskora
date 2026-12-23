package com.taskora.gateway.loginlimit;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.reachedIdentity;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-007, 025, 026 — limite E9 autorisée par la configuration, commandée par le fichier. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
class LoginLimitFilterTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");
  private static final String REFUSAL =
      "{\"error\":\"Trop de tentatives de connexion. Réessayez plus tard.\"}";

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired Environment environment;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    identityAnswers(FIX, 401);
    writeSwitch(FIX, "on");
    awaitLimit(true);
    FIX.resetAll();
    identityAnswers(FIX, 401);
  }

  private static String freshEmail() {
    return "u" + UUID.randomUUID() + "@example.test";
  }

  private int attempt(String email) {
    return login(port, credentials(email)).status();
  }

  private int eleventhStatus() {
    String email = freshEmail();
    for (int i = 0; i < 10; i++) {
      attempt(email);
    }
    return attempt(email);
  }

  private void awaitLimit(boolean active) {
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(eleventhStatus()).isEqualTo(active ? 429 : 401));
  }

  @Test
  @DisplayName("SC-GW-007 — 11e tentative : 429 du contrat avec Retry-After, identity non appelée")
  void eleventhAttemptGets429() {
    String email = freshEmail();
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(email)).as("tentative " + (i + 1)).isEqualTo(401);
    }

    RawHttp.Response r = login(port, credentials(email));

    assertThat(r.status()).isEqualTo(429);
    assertThat(r.bodyText()).isEqualTo(REFUSAL);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(Long.parseLong(r.header("Retry-After"))).isBetween(1L, 900L);
    assertThat(reachedIdentity(FIX)).isEqualTo(10);
  }

  @Test
  @DisplayName("SC-GW-007 — e-mail en casse différente : même compteur")
  void emailCaseSharesTheCounter() {
    String email = freshEmail();
    for (int i = 0; i < 10; i++) {
      attempt(email);
    }

    assertThat(attempt(email.toUpperCase(java.util.Locale.ROOT))).isEqualTo(429);
  }

  @Test
  @DisplayName("SC-GW-007 — une connexion réussie remet le compteur de l'e-mail à zéro")
  void successResetsTheCounter() {
    String email = freshEmail();
    for (int i = 0; i < 9; i++) {
      attempt(email);
    }
    identityAnswers(FIX, 200);
    assertThat(attempt(email)).isEqualTo(200);
    identityAnswers(FIX, 401);

    for (int i = 0; i < 10; i++) {
      assertThat(attempt(email)).isEqualTo(401);
    }
    assertThat(attempt(email)).isEqualTo(429);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {400, 413, 500, 502, 503})
  @DisplayName("SC-GW-026 — seuls les 401 comptent comme échecs")
  void onlyUnauthorizedCounts(int status) {
    identityAnswers(FIX, status);
    String email = freshEmail();

    for (int i = 0; i < 15; i++) {
      assertThat(attempt(email)).isEqualTo(status);
    }
  }

  @Test
  @DisplayName("SC-GW-026 — 50 tentatives simultanées : au plus 10 atteignent identity")
  void fiftyConcurrentAttempts() throws Exception {
    FIX.server("IDENTITY_UPSTREAM")
        .stubFor(
            WireMock.post("/api/auth/login")
                .atPriority(1)
                .willReturn(WireMock.aResponse().withStatus(401).withFixedDelay(500)));
    String email = freshEmail();
    List<Integer> statuses = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(50)) {
      List<Future<Integer>> results = new ArrayList<>();
      for (int i = 0; i < 50; i++) {
        results.add(pool.submit(() -> attempt(email)));
      }
      for (Future<Integer> result : results) {
        statuses.add(result.get());
      }
    }

    assertThat(reachedIdentity(FIX)).isLessThanOrEqualTo(10);
    assertThat(statuses).filteredOn(s -> s == 429).hasSizeGreaterThanOrEqualTo(40);
  }

  @Test
  @DisplayName("SC-GW-026 — limite active : le corps est relayé octet pour octet")
  void bodyIsRelayedByteForByte() {
    byte[] body =
        ("  {\"password\" : \"é€ \\u0041\",\n\"email\":\"" + freshEmail() + "\" }\r\n")
            .getBytes(StandardCharsets.UTF_8);

    assertThat(login(port, body).status()).isEqualTo(401);

    assertThat(
            FIX.server("IDENTITY_UPSTREAM").getAllServeEvents().getFirst().getRequest().getBody())
        .isEqualTo(body);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {64, 70 * 1024})
  @DisplayName(
      "SC-GW-026 — corps non JSON ou de plus de 64 Kio : relayé à l'identique, compteur commun")
  void unreadableBodyIsRelayedUntouched(int size) {
    // Le compteur commun vaut pour toute la classe : on repart de zéro.
    writeSwitch(FIX, "off");
    awaitLimit(false);
    writeSwitch(FIX, "on");
    awaitLimit(true);
    FIX.resetAll();
    identityAnswers(FIX, 401);
    byte[] body = "x".repeat(size).getBytes(StandardCharsets.UTF_8);

    for (int i = 0; i < 10; i++) {
      assertThat(login(port, body).status()).as("tentative " + (i + 1)).isEqualTo(401);
    }
    assertThat(login(port, body).status()).isEqualTo(429);
    assertThat(login(port, body).status()).isEqualTo(429);

    assertThat(FIX.server("IDENTITY_UPSTREAM").getAllServeEvents())
        .hasSize(10)
        .allSatisfy(e -> assertThat(e.getRequest().getBody()).isEqualTo(body));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/api/auth/login?x=1", "/api/auth/%6Cogin", "/api/auth//login"})
  @DisplayName("SC-GW-026 — la limite ne se contourne pas par l'écriture du chemin")
  void pathSpellingDoesNotBypass(String path) {
    String email = freshEmail();
    for (int i = 0; i < 10; i++) {
      attempt(email);
    }

    RawHttp.Response r = RawHttp.send(port, "POST", path, credentials(email));

    assertThat(r.status()).isEqualTo(429);
  }

  @Test
  @DisplayName("SC-GW-026 — les autres routes d'authentification ne sont pas limitées")
  void onlyLoginIsLimited() {
    byte[] body = credentials(freshEmail());

    for (int i = 0; i < 12; i++) {
      assertThat(RawHttp.send(port, "POST", "/api/auth/register", body).status()).isEqualTo(401);
    }
  }

  @Test
  @DisplayName(
      "SC-GW-025 — on, off, on à chaud : en off 15 échecs donnent 15 fois 401 ; le retour vide les compteurs")
  void switchActsHotAndClearsCounters() {
    String email = freshEmail();
    for (int i = 0; i < 10; i++) {
      attempt(email);
    }
    assertThat(attempt(email)).isEqualTo(429);

    writeSwitch(FIX, "off");
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(attempt(email)).isEqualTo(401));
    for (int i = 0; i < 15; i++) {
      assertThat(attempt(email)).isEqualTo(401);
    }

    writeSwitch(FIX, "on");
    awaitLimit(true);
    assertThat(attempt(email)).as("compteur vidé").isEqualTo(401);
  }

  @Test
  @DisplayName("SC-GW-007 / G-ADR-14 — compteur par IP livré coupé (0)")
  void perIpCounterIsOffByDefault() {
    assertThat(environment.getProperty("gateway.login-limit.max-failures-per-ip", Integer.class))
        .isZero();
  }
}
