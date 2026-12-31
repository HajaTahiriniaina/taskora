package com.taskora.identity.config;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.identity.support.ApiTestBase;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Ordre de travail phase 3 §5.1 (U12, board-migration.md §5.3), lot R6 — URL et secret de
 * consommation des invitations : {@code identity.invitations.claim-url} ({@code
 * INVITATION_CLAIM_URL}) et {@code identity.invitations.claim-secret} ({@code
 * INVITATION_CLAIM_SECRET}), obligatoires, sans repli, utilisés ENSEMBLE par {@code
 * SymfonyInvitationClaimClient}. Deux cibles WireMock (ancienne adresse « A », board-service « B »)
 * qui n'acceptent chacune que leur secret : un message envoyé à la mauvaise cible avec le mauvais
 * secret → 401 → {@code FAILED}. Les anciennes variables de Symfony sont sans effet.
 */
class InvitationClaimUrlConfigTest {
  private static final String PATH = "/internal/invitations/claim";

  /** Ancien secret, seul accepté par la cible A ; aussi le défaut de claim d'ApiTestBase. */
  static final String SECRET_A = ApiTestBase.INTERNAL_SECRET;

  /** Secret accepté par la cible B (board-service) : INTERNAL_SECRET_IDENTITY_TO_BOARD. */
  static final String SECRET_B = "test-identity-to-board-secret-fedcba9876543210";

  static final WireMockServer TARGET_A = new WireMockServer(wireMockConfig().dynamicPort());
  static final WireMockServer TARGET_B = new WireMockServer(wireMockConfig().dynamicPort());

  @BeforeAll
  static void start() {
    if (!TARGET_A.isRunning()) {
      TARGET_A.start();
    }
    if (!TARGET_B.isRunning()) {
      TARGET_B.start();
    }
  }

  @AfterAll
  static void stop() {
    TARGET_A.stop();
    TARGET_B.stop();
  }

  /** Chaque cible n'accepte que son secret : tout autre → 401. */
  static void stubTargets() {
    for (Object[] t : new Object[][] {{TARGET_A, SECRET_A}, {TARGET_B, SECRET_B}}) {
      WireMockServer server = (WireMockServer) t[0];
      if (!server.isRunning()) {
        server.start();
      }
      server.resetAll();
      server.stubFor(
          post(urlEqualTo(PATH))
              .atPriority(5)
              .willReturn(
                  aResponse()
                      .withStatus(401)
                      .withHeader("Content-Type", "application/json")
                      .withBody("{\"error\":\"Accès interne refusé.\"}")));
      server.stubFor(
          post(urlEqualTo(PATH))
              .atPriority(1)
              .withHeader("X-Internal-Secret", equalTo((String) t[1]))
              .willReturn(
                  aResponse()
                      .withStatus(200)
                      .withHeader("Content-Type", "application/json")
                      .withBody("{\"claimed\":0,\"boardIds\":[]}")));
    }
  }

  static List<LoggedRequest> calls(WireMockServer server) {
    return server.findAll(postRequestedFor(urlEqualTo(PATH)));
  }

  /** Base commune : inscription, puis statut du premier message de claim. */
  abstract static class ClaimScenario extends ApiTestBase {
    @BeforeEach
    void targets() {
      stubTargets();
    }

    String registerAndClaimStatus() throws Exception {
      MvcResult r = register("Camille", "camille@exemple.fr", "motdepasse");
      assertThat(r.getResponse().getStatus()).as("inscription inchangée : 201").isEqualTo(201);
      List<Map<String, Object>> claims =
          query(
              "SELECT status FROM identity.outbox_message"
                  + " WHERE destination = 'symfony-invitations' ORDER BY id");
      assertThat(claims).isNotEmpty();
      return (String) claims.getFirst().get("status");
    }
  }

  @Nested
  @DisplayName("Anciennes variables quelconques : sans effet")
  class OldVariablesIgnored extends ClaimScenario {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      start();
      r.add("SYMFONY_INTERNAL_URL", TARGET_A::baseUrl);
      r.add("INTERNAL_API_SECRET", () -> SECRET_A);
      r.add("identity.symfony.internal-url", TARGET_A::baseUrl);
      r.add("identity.symfony.internal-secret", () -> SECRET_A);
      r.add("INVITATION_CLAIM_URL", TARGET_B::baseUrl);
      r.add("INVITATION_CLAIM_SECRET", () -> SECRET_B);
    }

    @org.junit.jupiter.api.Test
    @DisplayName(
        "§5.1 (R6) — anciennes variables quelconques : livré à B avec le secret de claim, rien à"
            + " l'ancienne adresse")
    void noEffect() throws Exception {
      assertThat(registerAndClaimStatus()).isEqualTo("DELIVERED");
      assertThat(calls(TARGET_B)).hasSize(1);
      assertThat(calls(TARGET_B).getFirst().getHeader("X-Internal-Secret")).isEqualTo(SECRET_B);
      assertThat(calls(TARGET_A)).isEmpty();
    }
  }

  @Nested
  @DisplayName("Anciennes variables vides : sans effet")
  class EmptyOldVariablesIgnored extends ClaimScenario {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      start();
      r.add("SYMFONY_INTERNAL_URL", () -> "");
      r.add("INTERNAL_API_SECRET", () -> "");
      r.add("identity.symfony.internal-url", () -> "");
      r.add("identity.symfony.internal-secret", () -> "");
      r.add("INVITATION_CLAIM_URL", TARGET_B::baseUrl);
      r.add("INVITATION_CLAIM_SECRET", () -> SECRET_B);
    }

    @org.junit.jupiter.api.Test
    @DisplayName(
        "§5.1 (R6) — anciennes variables vides : livré à B avec le secret de claim, rien à"
            + " l'ancienne adresse")
    void noEffect() throws Exception {
      assertThat(registerAndClaimStatus()).isEqualTo("DELIVERED");
      assertThat(calls(TARGET_B)).hasSize(1);
      assertThat(calls(TARGET_B).getFirst().getHeader("X-Internal-Secret")).isEqualTo(SECRET_B);
      assertThat(calls(TARGET_A)).isEmpty();
    }
  }

  @Nested
  @DisplayName("identity.invitations.claim-url et claim-secret explicites")
  class ExplicitProperties extends ClaimScenario {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      start();
      r.add("identity.invitations.claim-url", TARGET_B::baseUrl);
      r.add("identity.invitations.claim-secret", () -> SECRET_B);
    }

    @org.junit.jupiter.api.Test
    @DisplayName(
        "§5.1 / U12 — claim-url et claim-secret utilisés ENSEMBLE → livré à board-service (B) avec son secret, rien vers A")
    void usedTogether() throws Exception {
      assertThat(registerAndClaimStatus()).isEqualTo("DELIVERED");
      assertThat(calls(TARGET_B)).hasSize(1);
      assertThat(calls(TARGET_B).getFirst().getHeader("X-Internal-Secret")).isEqualTo(SECRET_B);
      assertThat(calls(TARGET_A)).isEmpty();
    }
  }

  @Nested
  @DisplayName("Variables INVITATION_CLAIM_URL et INVITATION_CLAIM_SECRET (application.yml)")
  class EnvironmentVariables extends ClaimScenario {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      start();
      r.add("INVITATION_CLAIM_URL", TARGET_B::baseUrl);
      r.add("INVITATION_CLAIM_SECRET", () -> SECRET_B);
    }

    @org.junit.jupiter.api.Test
    @DisplayName(
        "§5.1 — INVITATION_CLAIM_URL / INVITATION_CLAIM_SECRET lues par application.yml → livré à B")
    void environmentMapping() throws Exception {
      assertThat(registerAndClaimStatus()).isEqualTo("DELIVERED");
      assertThat(calls(TARGET_B)).hasSize(1);
      assertThat(calls(TARGET_A)).isEmpty();
    }
  }

  @Nested
  @DisplayName("Mauvaise cible avec le mauvais secret")
  class WrongTargetWrongSecret extends ClaimScenario {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
      start();
      r.add("identity.invitations.claim-url", TARGET_B::baseUrl);
      r.add("identity.invitations.claim-secret", () -> SECRET_A);
    }

    @org.junit.jupiter.api.Test
    @DisplayName(
        "§5.1 / U12 — board-service (B) reçoit un autre secret → 401 → FAILED (non rejouable)")
    void wrongSecretFails() throws Exception {
      assertThat(registerAndClaimStatus()).isEqualTo("FAILED");
      assertThat(calls(TARGET_B)).hasSize(1);
      assertThat(calls(TARGET_A)).isEmpty();
    }
  }

  @Nested
  @DisplayName("Démarrage")
  @ExtendWith(OutputCaptureExtension.class)
  class Startup {
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(IdentityProperties.class)
    static class PropertiesOnly {}

    private ApplicationContextRunner runner(String claimSecret) {
      return runner(claimSecret, "http://board:8080");
    }

    private ApplicationContextRunner runner(String claimSecret, String claimUrl) {
      Map<String, Object> props = new LinkedHashMap<>();
      props.put("identity.jwt.private-key-path", "/tmp/absent/private.pem");
      props.put("identity.jwt.public-key-path", "/tmp/absent/public.pem");
      props.put("identity.jwt.ttl", "604800");
      props.put("identity.legacy.schema", "taskora");
      props.put("identity.legacy.zone", "Europe/Paris");
      props.put("identity.password.bcrypt-cost", "4");
      props.put("identity.registration.mode", "public");
      props.put("identity.outbox.relay.enabled", "false");
      if (claimUrl != null) {
        props.put("identity.invitations.claim-url", claimUrl);
      }
      if (claimSecret != null) {
        props.put("identity.invitations.claim-secret", claimSecret);
      }
      return new ApplicationContextRunner()
          .withUserConfiguration(PropertiesOnly.class)
          .withInitializer(context ->
              context
                  .getEnvironment()
                  .getPropertySources()
                  .addFirst(new MapPropertySource("claim", props)));
    }

    @ParameterizedTest(name = "claim-secret = \"{0}\"")
    @ValueSource(strings = {"", " ", "\t", " \t \n "})
    @DisplayName(
        "§5.1 — secret de claim vide ou blanc → démarrage refusé, message nommant INVITATION_CLAIM_SECRET, sans valeur")
    void blankClaimSecretRefused(String secret, CapturedOutput output) {
      runner(secret)
          .run(context -> {
            assertThat(context).hasFailed();
            List<String> messages = new ArrayList<>();
            for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
              messages.add(String.valueOf(t.getMessage()));
            }
            assertThat(String.join("\n", messages))
                .contains("INVITATION_CLAIM_SECRET")
                .doesNotContain(SECRET_A);
          });
      assertThat(output.getAll()).doesNotContain(SECRET_A);
    }

    @org.junit.jupiter.api.Test
    @DisplayName("§5.1 — secret de claim non vide → démarrage ; aucun secret dans toString")
    void claimSecretBound() {
      runner(SECRET_B)
          .run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(IdentityProperties.class).toString())
                .doesNotContain(SECRET_B)
                .doesNotContain(SECRET_A);
          });
    }

    @ParameterizedTest(name = "claim-url = \"{0}\"")
    @ValueSource(strings = {"", " ", "board:8080", "ftp://board:8080", "http://", "http:///x"})
    @DisplayName(
        "m5 (§12.2) — INVITATION_CLAIM_URL vide, relative, sans hôte ou hors http(s) → démarrage"
            + " refusé, message nommant INVITATION_CLAIM_URL, sans secret")
    void invalidClaimUrlRefused(String claimUrl, CapturedOutput output) {
      runner(SECRET_B, claimUrl)
          .run(context -> {
            assertThat(context).hasFailed();
            List<String> messages = new ArrayList<>();
            for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
              messages.add(String.valueOf(t.getMessage()));
            }
            assertThat(String.join("\n", messages))
                .contains("INVITATION_CLAIM_URL")
                .doesNotContain(SECRET_B)
                .doesNotContain(SECRET_A);
          });
      assertThat(output.getAll()).doesNotContain(SECRET_B).doesNotContain(SECRET_A);
    }

    @org.junit.jupiter.api.Test
    @DisplayName(
        "§5.1 (R6) — INVITATION_CLAIM_SECRET ou INVITATION_CLAIM_URL absent → démarrage refusé,"
            + " variable nommée, sans repli")
    void absentClaimVariableRefused() {
      for (String[] c :
          new String[][] {
            {null, "http://board:8080", "INVITATION_CLAIM_SECRET"},
            {SECRET_B, null, "INVITATION_CLAIM_URL"},
            {null, null, "INVITATION_CLAIM_URL"}
          }) {
        runner(c[0], c[1])
            .run(context -> {
              assertThat(context).hasFailed();
              List<String> messages = new ArrayList<>();
              for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
                messages.add(String.valueOf(t.getMessage()));
              }
              assertThat(String.join("\n", messages)).contains(c[2]).doesNotContain(SECRET_B);
            });
      }
    }

    @org.junit.jupiter.api.Test
    @DisplayName(
        "§5.1 (R6) — application.yml : les deux variables de claim, vides par défaut, aucune de"
            + " Symfony")
    void applicationYml() throws java.io.IOException {
      String yml =
          java.nio.file.Files.readString(
              java.nio.file.Path.of("src/main/resources/application.yml"));
      assertThat(yml)
          .contains("${INVITATION_CLAIM_URL:}")
          .contains("${INVITATION_CLAIM_SECRET:}")
          .doesNotContain("SYMFONY_INTERNAL_URL")
          .doesNotContain("INTERNAL_API_SECRET");
    }

    @ParameterizedTest(name = "claim-url = \"{0}\"")
    @ValueSource(strings = {"http://board:8080", "http://api:80", "https://board.exemple.test"})
    @DisplayName("m5 (§12.2) — INVITATION_CLAIM_URL http(s) absolue avec hôte → démarrage")
    void validClaimUrlAccepted(String claimUrl) {
      runner(SECRET_B, claimUrl).run(context -> assertThat(context).hasNotFailed());
    }
  }
}
