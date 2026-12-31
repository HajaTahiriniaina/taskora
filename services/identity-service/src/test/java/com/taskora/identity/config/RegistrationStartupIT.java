package com.taskora.identity.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.IdentityServiceApplication;
import com.taskora.identity.support.AppArgs;
import com.taskora.identity.support.LinkTokenForge;
import com.taskora.identity.support.MariaDbContainerSupport;
import com.taskora.identity.support.TestKeys;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * SC-PROD-105 : démarrage réel d'identity (vraie base). Un refus nomme la variable, jamais sa
 * valeur, dans toute la chaîne de causes comme dans la sortie de Spring.
 */
@ExtendWith(OutputCaptureExtension.class)
class RegistrationStartupIT {
  private static final String SHORT_SECRET = "secret-de-31-caracteres-7f3a9c1";

  @AfterAll
  static void closeRootPool() {
    MariaDbContainerSupport.closeRootPool();
  }

  /** Démarre le service ; rend l'échec, ou null après avoir refermé un démarrage réussi. */
  private static Throwable start(String... registration) {
    List<String> args = AppArgs.base();
    args.add("--server.port=0");
    args.add("--management.server.port=0");
    args.add("--identity.outbox.relay.enabled=false");
    args.addAll(List.of(registration));
    try (ConfigurableApplicationContext context =
        new SpringApplication(IdentityServiceApplication.class).run(args.toArray(String[]::new))) {
      return null;
    } catch (RuntimeException e) {
      return e;
    }
  }

  private static void assertRefused(
      CapturedOutput output, String variable, String forbidden, String... registration) {
    Throwable failure = start(registration);
    assertThat(failure).as("démarrage refusé attendu").isNotNull();
    List<String> messages = new ArrayList<>();
    for (Throwable t = failure; t != null; t = t.getCause()) {
      messages.add(String.valueOf(t.getMessage()));
    }
    String causes = String.join("\n", messages);
    assertThat(causes).contains(variable);
    assertThat(output.getAll()).contains(variable);
    List<String> secrets = new ArrayList<>();
    secrets.add(AppArgs.CLAIM_SECRET);
    secrets.add(TestKeys.shared().passphrase());
    secrets.add(MariaDbContainerSupport.IDENTITY_PASSWORD);
    if (forbidden != null) {
      secrets.add(forbidden);
    }
    for (String secret : secrets) {
      assertThat(causes).doesNotContain(secret);
      assertThat(output.getAll()).doesNotContain(secret);
    }
  }

  @Test
  @DisplayName("SC-PROD-105 mode inconnu : refus nommant TASKORA_REGISTRATION sans la valeur")
  void unknownMode(CapturedOutput output) {
    assertRefused(
        output,
        "TASKORA_REGISTRATION",
        "valeur-inconnue-7f3a",
        "--TASKORA_REGISTRATION=valeur-inconnue-7f3a",
        "--SIGNUP_INVITE_SECRET=" + LinkTokenForge.SECRET);
  }

  @ParameterizedTest(name = "mode « {0} »")
  @ValueSource(strings = {"", "PUBLIC", "Public", "INVITATION", "Invitation"})
  @DisplayName("SC-PROD-105 mode vide ou en autre casse : refus")
  void emptyOrMiscasedMode(String mode, CapturedOutput output) {
    assertRefused(
        output,
        "TASKORA_REGISTRATION",
        LinkTokenForge.SECRET,
        "--TASKORA_REGISTRATION=" + mode,
        "--SIGNUP_INVITE_SECRET=" + LinkTokenForge.SECRET);
  }

  @Test
  @DisplayName(
      "SC-PROD-105 secret absent (mode invitation par défaut) : le message cite aussi le mode public")
  void absentSecret(CapturedOutput output) {
    assertRefused(output, "SIGNUP_INVITE_SECRET", null);
    assertThat(output.getAll()).contains("TASKORA_REGISTRATION=public");
    Throwable failure = start("--TASKORA_REGISTRATION=invitation");
    assertThat(failure)
        .isNotNull()
        .satisfies(f -> {
          StringBuilder causes = new StringBuilder();
          for (Throwable t = f; t != null; t = t.getCause()) {
            causes.append(t.getMessage()).append('\n');
          }
          assertThat(causes.toString())
              .contains("SIGNUP_INVITE_SECRET")
              .contains("TASKORA_REGISTRATION=public");
        });
  }

  @ParameterizedTest(name = "{0} caractères blancs")
  @ValueSource(ints = {0, 3, 40})
  @DisplayName("SC-PROD-105 secret vide ou blanc en mode invitation : refus")
  void blankSecret(int spaces, CapturedOutput output) {
    assertRefused(
        output,
        "SIGNUP_INVITE_SECRET",
        null,
        "--TASKORA_REGISTRATION=invitation",
        "--SIGNUP_INVITE_SECRET=" + " ".repeat(spaces));
  }

  @ParameterizedTest(name = "mode {0}")
  @ValueSource(strings = {"invitation", "public"})
  @DisplayName("SC-PROD-105 secret de 31 caractères : refus dans les deux modes, sans la valeur")
  void shortSecret(String mode, CapturedOutput output) {
    assertThat(SHORT_SECRET).hasSize(31);
    assertRefused(
        output,
        "SIGNUP_INVITE_SECRET",
        SHORT_SECRET,
        "--TASKORA_REGISTRATION=" + mode,
        "--SIGNUP_INVITE_SECRET=" + SHORT_SECRET);
  }

  @ParameterizedTest(name = "mode {0}, égal à {1}")
  @CsvSource({
    "invitation,INVITATION_CLAIM_SECRET",
    "invitation,JWT_PASSPHRASE",
    "public,INVITATION_CLAIM_SECRET",
    "public,JWT_PASSPHRASE"
  })
  @DisplayName("SC-PROD-105 secret égal à un autre secret du service : refus")
  void reusedSecret(String mode, String other, CapturedOutput output) {
    String reused =
        "JWT_PASSPHRASE".equals(other) ? TestKeys.shared().passphrase() : AppArgs.CLAIM_SECRET;
    assertThat(reused.length()).as("assez long pour ne tester que l'égalité").isGreaterThan(31);
    assertRefused(
        output,
        "SIGNUP_INVITE_SECRET",
        reused,
        "--TASKORA_REGISTRATION=" + mode,
        "--SIGNUP_INVITE_SECRET=" + reused);
  }

  @Test
  @DisplayName("SC-PROD-105 public sans secret, ou secret vide : démarre")
  void publicWithoutSecret() {
    assertThat(start("--TASKORA_REGISTRATION=public")).isNull();
    assertThat(start("--TASKORA_REGISTRATION=public", "--SIGNUP_INVITE_SECRET=")).isNull();
  }

  @Test
  @DisplayName("SC-PROD-105 invitation avec un secret de 32 caractères : démarre")
  void thirtyTwoCharacters() {
    String secret = SHORT_SECRET + "x";
    assertThat(secret).hasSize(32);
    assertThat(start("--SIGNUP_INVITE_SECRET=" + secret)).isNull();
  }
}
