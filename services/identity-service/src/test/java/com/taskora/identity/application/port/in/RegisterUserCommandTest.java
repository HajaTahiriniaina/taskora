package com.taskora.identity.application.port.in;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RegisterUserCommandTest {
  @Test
  @DisplayName("SC-PROD-101 toString de l'inscription : ni secret ni donnée personnelle")
  void toStringHidesEverything() {
    RegisterUserCommand command =
        new RegisterUserCommand(
            "Nom-Personnel",
            "adresse-personnelle@exemple.test",
            "motdepasse-de-test",
            "jeton.d-invitation-de-test");

    assertThat(command.toString())
        .doesNotContain("motdepasse-de-test")
        .doesNotContain("jeton.d-invitation-de-test")
        .doesNotContain("adresse-personnelle@exemple.test")
        .doesNotContain("Nom-Personnel");
  }
}
