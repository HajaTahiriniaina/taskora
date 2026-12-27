package com.taskora.imports.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-064 — échéance de production de l'abandon. */
class AbandonLimitsTest {
  @Test
  @DisplayName("SC-IMPORT-064 échéance de 45 s en production")
  void defaults() {
    assertThat(AbandonLimits.defaults().deadline()).isEqualTo(Duration.ofSeconds(45));
  }
}
