package com.taskora.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringApplicationHook;
import org.springframework.boot.SpringApplicationRunListener;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.bootstrap.ConfigurableBootstrapContext;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-PROD-107, P-ADR-1 point 5 : tri des options par {@code launch}. Tout démarrage de Spring est
 * interrompu avant son contexte : aucun port ne peut être ouvert.
 */
@ExtendWith(OutputCaptureExtension.class)
class LinkOptionRefusalTest {
  private static final String VALUE = "valeur-a-ne-pas-citer@exemple.test";

  private static final class SpringStarted extends RuntimeException {
    private static final long serialVersionUID = 1L;
  }

  /** Code rendu par launch (vide si Spring a été lancé) et types web des lancements. */
  private record Launch(OptionalInt exit, List<WebApplicationType> started) {}

  private static Launch launch(String argument) {
    List<WebApplicationType> started = new ArrayList<>();
    SpringApplicationHook hook =
        application ->
            new SpringApplicationRunListener() {
              @Override
              public void starting(ConfigurableBootstrapContext bootstrapContext) {
                started.add(application.getWebApplicationType());
                throw new SpringStarted();
              }
            };
    OptionalInt[] exit = {OptionalInt.empty()};
    try {
      SpringApplication.withHook(
          hook,
          () -> {
            exit[0] = IdentityServiceApplication.launch(argument);
          });
    } catch (SpringStarted expected) {
      // Démarrage interrompu : « started » le constate.
    }
    return new Launch(exit[0], started);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "--identity.reset_link=",
        "--identity.resetlink=",
        "--identity.reset=",
        "--identity.invit=",
        "--identity.Invite=",
        "-identity.invite=",
        "identity.invite=",
        "-identity.reset-link="
      })
  @DisplayName("SC-PROD-107 option de lien mal écrite : code 1, sans Spring, valeur non citée")
  void misspelledOption(String option, CapturedOutput output) {
    Launch launch = launch(option + VALUE);

    assertThat(launch.started()).as("aucun contexte Spring, donc aucun port").isEmpty();
    assertThat(launch.exit()).isEqualTo(OptionalInt.of(1));
    assertThat(output.getErr()).as("refus expliqué").isNotBlank();
    assertThat(output.getAll()).doesNotContain(VALUE).doesNotContain("valeur-a-ne-pas-citer");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "--identity.invitations.claim-url=http://127.0.0.1:9",
        "--identity.invitations.claim-secret=secret-de-test-0123456789abcdef0123",
        "--identity.registration.mode=public",
        "--identity.registration.secret=secret-de-test-0123456789abcdef0123"
      })
  @DisplayName("SC-PROD-107 une propriété du service n'est pas prise pour une commande")
  void serviceProperty(String argument) {
    Launch launch = launch(argument);

    assertThat(launch.started())
        .as("service web démarré normalement")
        .containsExactly(WebApplicationType.SERVLET);
    assertThat(launch.exit()).isEmpty();
  }
}
