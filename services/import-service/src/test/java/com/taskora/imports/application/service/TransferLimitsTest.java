package com.taskora.imports.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-027 et SC-IMPORT-053 — les valeurs de production d'une passe. */
class TransferLimitsTest {

  @Test
  @DisplayName(
      "SC-IMPORT-027 40 s pour démarrer, 45 s de téléchargement, fenêtre de 5 s, envoi 60 s, 500")
  void productionValues() {
    assertThat(TransferLimits.defaults())
        .isEqualTo(
            new TransferLimits(
                Duration.ofSeconds(40),
                Duration.ofSeconds(45),
                Duration.ofSeconds(5),
                Duration.ofSeconds(60),
                500));
  }
}
