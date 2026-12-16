package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-ATTACH-054 — {@code preview_key} « vraie » au sens de PHP (A-ATT-23 point 2). */
class PreviewKeyRuleTest {
  @Test
  @DisplayName("SC-ATTACH-054 preview_key nulle : aperçu inconnu")
  void nullIsUnknown() {
    assertThat(PreviewKeyRule.isKnown(null)).isFalse();
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"", "0"})
  @DisplayName("SC-ATTACH-054 preview_key fausse au sens de PHP : aperçu inconnu")
  void phpFalsyIsUnknown(String value) {
    assertThat(PreviewKeyRule.isKnown(value)).isFalse();
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(
      strings = {
        " ",
        "00",
        "0.0",
        "false",
        "1",
        "../x.pdf",
        "legacy/ancien.pdf",
        "2026/12/0123456789abcdef0123456789abcdef/apercu.pdf"
      })
  @DisplayName("SC-ATTACH-054 toute autre chaîne : aperçu connu, sans contrôle de motif")
  void anythingElseIsKnown(String value) {
    assertThat(PreviewKeyRule.isKnown(value)).isTrue();
  }
}
