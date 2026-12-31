package com.taskora.identity.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

/**
 * SC-IDENT-036 (ADR A18), lot R6 : identity-service refuse de démarrer si {@code
 * INVITATION_CLAIM_URL} ou {@code INVITATION_CLAIM_SECRET} est absent, vide ou composé d'espaces,
 * sans aucun repli ; le message nomme la variable, jamais une valeur. L'ancien {@code
 * INTERNAL_API_SECRET} n'existe plus : présent, il est sans effet et ne remplace rien.
 */
@ExtendWith(OutputCaptureExtension.class)
class InternalSecretStartupTest {
  private static final String SECRET_MESSAGE =
      "INVITATION_CLAIM_SECRET doit être défini et non vide.";
  private static final String URL_MESSAGE =
      "INVITATION_CLAIM_URL doit être une URL http(s) absolue.";
  private static final String PASSPHRASE = "passphrase-de-test-9f2c41";
  private static final String SECRET = "test-claim-secret-0123456789abcdef";
  private static final String OLD = "test-ancien-secret-fedcba9876543210";

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(IdentityProperties.class)
  static class PropertiesOnly {}

  private static Map<String, Object> properties(String claimUrl, String claimSecret) {
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("identity.jwt.private-key-path", "/tmp/absent/private.pem");
    props.put("identity.jwt.public-key-path", "/tmp/absent/public.pem");
    props.put("identity.jwt.passphrase", PASSPHRASE);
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
    return props;
  }

  /**
   * Injecte les valeurs telles quelles (withPropertyValues retire les espaces : un secret « blanc »
   * y deviendrait vide).
   */
  private static ApplicationContextRunner runner(Map<String, Object> props) {
    return new ApplicationContextRunner()
        .withUserConfiguration(PropertiesOnly.class)
        .withInitializer(context ->
            context
                .getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource("t", props)));
  }

  /** Noms de variables seuls, reliés par le vrai {@code application.yml}. */
  private static ApplicationContextRunner environment(Map<String, Object> variables) {
    variables.put("TASKORA_REGISTRATION", "public");
    return runner(variables).withInitializer(new ConfigDataApplicationContextInitializer());
  }

  private static String causeMessages(Throwable failure) {
    List<String> messages = new ArrayList<>();
    for (Throwable t = failure; t != null; t = t.getCause()) {
      messages.add(String.valueOf(t.getMessage()));
    }
    return String.join("\n", messages);
  }

  private static void assertRefused(ApplicationContextRunner runner, String expected) {
    runner.run(context -> {
      assertThat(context).hasFailed();
      assertThat(causeMessages(context.getStartupFailure()))
          .contains(expected)
          .doesNotContain(PASSPHRASE)
          .doesNotContain(SECRET)
          .doesNotContain(OLD);
    });
  }

  private static void assertStarts(ApplicationContextRunner runner) {
    runner.run(context -> {
      assertThat(context).hasNotFailed();
      IdentityProperties p = context.getBean(IdentityProperties.class);
      assertThat(p.invitations().claimSecret()).isEqualTo(SECRET);
      assertThat(p.invitations().claimUrl()).isEqualTo("http://board:8080");
      assertThat(p.toString()).doesNotContain(SECRET).doesNotContain(OLD);
    });
  }

  @ParameterizedTest(name = "secret = \"{0}\"")
  @ValueSource(strings = {"", " ", "   ", "\t", " \t \n "})
  @DisplayName(
      "SC-IDENT-036 — secret vide ou blanc → démarrage refusé, message nommant"
          + " INVITATION_CLAIM_SECRET")
  void blankSecretRefused(String secret, CapturedOutput output) {
    assertRefused(runner(properties("http://board:8080", secret)), SECRET_MESSAGE);
    assertThat(output.getAll()).doesNotContain(PASSPHRASE);
  }

  @Test
  @DisplayName(
      "SC-IDENT-036 — secret absent → démarrage refusé, même avec l'ancien INTERNAL_API_SECRET (aucun"
          + " repli)")
  void absentSecretRefused(CapturedOutput output) {
    assertRefused(runner(properties("http://board:8080", null)), SECRET_MESSAGE);
    assertRefused(
        environment(
            new LinkedHashMap<>(
                Map.of(
                    "INVITATION_CLAIM_URL", "http://board:8080",
                    "SYMFONY_INTERNAL_URL", "http://api:80",
                    "INTERNAL_API_SECRET", OLD))),
        SECRET_MESSAGE);
    assertThat(output.getAll()).doesNotContain(PASSPHRASE).doesNotContain(OLD);
  }

  @ParameterizedTest(name = "claim-url = \"{0}\"")
  @ValueSource(strings = {"", "   ", "\t"})
  @DisplayName("SC-IDENT-036 — URL vide ou blanche → démarrage refusé, INVITATION_CLAIM_URL nommée")
  void blankUrlRefused(String url) {
    assertRefused(runner(properties(url, SECRET)), URL_MESSAGE);
  }

  @Test
  @DisplayName(
      "SC-IDENT-036 — URL absente, ou section identity.invitations absente → INVITATION_CLAIM_URL"
          + " nommée, même avec l'ancien SYMFONY_INTERNAL_URL (aucun repli)")
  void absentUrlRefused(CapturedOutput output) {
    assertRefused(runner(properties(null, SECRET)), URL_MESSAGE);
    assertRefused(runner(properties(null, null)), URL_MESSAGE);
    assertRefused(
        environment(
            new LinkedHashMap<>(
                Map.of(
                    "INVITATION_CLAIM_SECRET", SECRET,
                    "SYMFONY_INTERNAL_URL", "http://api:80",
                    "INTERNAL_API_SECRET", OLD))),
        URL_MESSAGE);
    assertThat(output.getAll()).doesNotContain(SECRET).doesNotContain(OLD);
  }

  @Test
  @DisplayName(
      "SC-IDENT-036 — URL et secret non vides → démarrage réussi, valeurs liées telles quelles, secret"
          + " absent de toString")
  void nonBlankSecretStarts() {
    assertStarts(runner(properties("http://board:8080", SECRET)));
    assertStarts(
        environment(
            new LinkedHashMap<>(
                Map.of(
                    "INVITATION_CLAIM_URL",
                    "http://board:8080",
                    "INVITATION_CLAIM_SECRET",
                    SECRET))));
  }

  @ParameterizedTest(name = "ancien secret = \"{0}\"")
  @ValueSource(
      strings = {
        "",
        "   ",
        "test-claim-secret-0123456789abcdef",
        "test-ancien-secret-fedcba9876543210"
      })
  @DisplayName(
      "SC-IDENT-036 (R6) — INTERNAL_API_SECRET encore présent (vide, blanc, égal au secret de claim ou"
          + " quelconque) : sans effet, identity démarre avec le secret de claim")
  void oldVariableHasNoEffect(String old) {
    Map<String, Object> props = properties("http://board:8080", SECRET);
    props.put("identity.symfony.internal-url", "http://api:80");
    props.put("identity.symfony.internal-secret", old);
    assertStarts(runner(props));
    assertStarts(
        environment(
            new LinkedHashMap<>(
                Map.of(
                    "INVITATION_CLAIM_URL",
                    "http://board:8080",
                    "INVITATION_CLAIM_SECRET",
                    SECRET,
                    "SYMFONY_INTERNAL_URL",
                    "",
                    "INTERNAL_API_SECRET",
                    old))));
  }

  @Test
  @DisplayName("R6 — IdentityProperties n'a plus de composant symfony")
  void noSymfonyComponent() {
    assertThat(
            Arrays.stream(IdentityProperties.class.getRecordComponents())
                .map(RecordComponent::getName))
        .doesNotContain("symfony");
  }
}
