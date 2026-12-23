package com.taskora.gateway.loginlimit;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.reachedIdentity;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-026 — décision du 23/12 (contre-revue GC2, B2) : une tentative dont la gateway ne peut pas
 * lire l'e-mail compte dans le compteur commun ; seuls les 401 de l'amont comptent.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
class LoginLimitUnreadableBodyFilterTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");
  private static final String VALID =
      "\"email\":\"victim@example.test\",\"password\":\"mot-de-passe-de-test\"";

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  private static byte[] utf8(String body) {
    return body.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] withExtra(String member) {
    return utf8("{" + VALID + "," + member + "}");
  }

  private static byte[] withEmail(String value) {
    return utf8("{\"email\":" + value + ",\"password\":\"mot-de-passe-de-test\"}");
  }

  private static List<Named<byte[]>> forms() {
    return List.of(
        Named.of(
            "champ imbriqué 505 fois", withExtra("\"z\":" + "[".repeat(505) + "]".repeat(505))),
        Named.of("nom de clé de 50 001 caractères", withExtra("\"" + "k".repeat(50_001) + "\":1")),
        Named.of("entier de 1 001 chiffres", withExtra("\"z\":" + "7".repeat(1_001))),
        Named.of("décimal de 1 001 chiffres", withExtra("\"z\":1." + "7".repeat(1_000))),
        Named.of("JSON tronqué", utf8("{" + VALID)),
        Named.of("e-mail absent", utf8("{\"password\":\"mot-de-passe-de-test\"}")),
        Named.of("e-mail null", withEmail("null")),
        Named.of("e-mail nombre", withEmail("42")),
        Named.of("e-mail tableau", withEmail("[\"victim@example.test\"]")),
        Named.of("e-mail objet", withEmail("{\"v\":\"victim@example.test\"}")),
        Named.of("corps vide", new byte[0]),
        Named.of("corps au-delà de 64 Kio", withExtra("\"z\":\"" + "a".repeat(70 * 1024) + "\"")),
        Named.of(
            "encodage ISO-8859-1",
            "{\"email\":\"victim\u00E9@example.test\",\"password\":\"x\"}"
                .getBytes(StandardCharsets.ISO_8859_1)));
  }

  static Stream<Named<byte[]>> unreadableForms() {
    return forms().stream();
  }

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
            attempt(credentials(email));
          }
          assertThat(attempt(credentials(email))).isEqualTo(active ? 429 : 401);
        });
  }

  private int attempt(byte[] body) {
    return login(port, body).status();
  }

  /** Corps reçus par identity, dans l'ordre d'arrivée. */
  private static List<byte[]> relayed() {
    return FIX.server("IDENTITY_UPSTREAM").getAllServeEvents().reversed().stream()
        .map(e -> e.getRequest().getBody())
        .toList();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unreadableForms")
  @DisplayName(
      "SC-GW-026 — e-mail illisible : 10 réponses 401 puis 429, corps relayé octet pour octet")
  void unreadableFormIsCounted(byte[] body) {
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(body)).as("tentative " + (i + 1)).isEqualTo(401);
    }

    assertThat(attempt(body)).isEqualTo(429);
    assertThat(relayed()).hasSize(10).allSatisfy(b -> assertThat(b).isEqualTo(body));
  }

  @Test
  @DisplayName("SC-GW-026 — toutes formes confondues : 10 tentatives au total puis 429")
  void allFormsShareTheCommonCounter() {
    List<byte[]> sent = forms().stream().map(Named::getPayload).toList();
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(sent.get(i))).as("tentative " + (i + 1)).isEqualTo(401);
    }

    for (byte[] body : sent) {
      assertThat(attempt(body)).isEqualTo(429);
    }
    assertThat(attempt(credentials("é@example.test"))).as("e-mail non ASCII").isEqualTo(429);
    assertThat(relayed()).containsExactlyElementsOf(sent.subList(0, 10));
  }

  @Test
  @DisplayName(
      "SC-GW-026 — compteur commun rempli par des e-mails non ASCII : aucune forme illisible ne passe")
  void nonAsciiFailuresAlsoStopUnreadableBodies() {
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(credentials("u" + i + "é@example.test"))).isEqualTo(401);
    }

    for (Named<byte[]> form : forms()) {
      assertThat(attempt(form.getPayload())).as(form.getName()).isEqualTo(429);
    }
    assertThat(reachedIdentity(FIX)).isEqualTo(10);
  }

  @Test
  @DisplayName("SC-GW-026 — un amont qui répond 400 ne fait rien compter")
  void badRequestCountsNothing() {
    identityAnswers(FIX, 400);
    for (Named<byte[]> form : forms()) {
      assertThat(attempt(form.getPayload())).as(form.getName()).isEqualTo(400);
      assertThat(attempt(form.getPayload())).as(form.getName()).isEqualTo(400);
    }

    identityAnswers(FIX, 401);
    byte[] body = forms().getFirst().getPayload();
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(body)).as("tentative " + (i + 1)).isEqualTo(401);
    }
    assertThat(attempt(body)).isEqualTo(429);
  }

  @Test
  @DisplayName("SC-GW-026 — un succès sur un corps illisible ne vide pas le compteur commun")
  void successDoesNotEmptyTheCommonCounter() {
    byte[] body = forms().getFirst().getPayload();
    for (int i = 0; i < 9; i++) {
      assertThat(attempt(body)).isEqualTo(401);
    }
    identityAnswers(FIX, 200);
    assertThat(attempt(body)).isEqualTo(200);
    identityAnswers(FIX, 401);

    assertThat(attempt(body)).as("dixième échec").isEqualTo(401);
    assertThat(attempt(body)).as("onzième").isEqualTo(429);
  }

  @Test
  @DisplayName("SC-GW-026 — 50 corps illisibles simultanés : au plus 10 atteignent identity")
  void fiftyConcurrentUnreadableBodies() throws Exception {
    byte[] body = forms().getFirst().getPayload();
    List<Integer> statuses = new ArrayList<>();
    try (ExecutorService pool = Executors.newFixedThreadPool(50)) {
      List<Future<Integer>> results = new ArrayList<>();
      for (int i = 0; i < 50; i++) {
        results.add(pool.submit(() -> attempt(body)));
      }
      for (Future<Integer> result : results) {
        statuses.add(result.get());
      }
    }

    assertThat(statuses).filteredOn(s -> s == 401).hasSize(10);
    assertThat(statuses).filteredOn(s -> s == 429).hasSize(40);
    assertThat(reachedIdentity(FIX)).isEqualTo(10);
  }

  @Test
  @DisplayName("SC-GW-026 — un e-mail ASCII légitime n'est pas bloqué par les corps illisibles")
  void legitimateAsciiEmailIsNotBlocked() {
    List<byte[]> sent = forms().stream().map(Named::getPayload).toList();
    sent.forEach(this::attempt);
    assertThat(attempt(sent.getFirst())).as("compteur commun plein").isEqualTo(429);

    byte[] legitimate = credentials("victim@example.test");
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(legitimate)).as("tentative " + (i + 1)).isEqualTo(401);
    }
    assertThat(attempt(legitimate)).isEqualTo(429);
  }
}
