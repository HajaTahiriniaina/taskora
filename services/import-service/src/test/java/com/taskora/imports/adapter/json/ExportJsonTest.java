package com.taskora.imports.adapter.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Décodage partagé par le web et la commande (I-ADR-13 point 5, I-ADR-11). */
class ExportJsonTest {
  private static final String INVALID = "JSON invalide.";

  private static Object decode(String text) {
    return ExportJson.decode(text.getBytes(StandardCharsets.UTF_8));
  }

  private static void refused(byte[] content) {
    assertThatThrownBy(() -> ExportJson.decode(content))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(INVALID);
  }

  private static String zeros(int n) {
    return "{\"x\":[" + "0,".repeat(n - 1) + "0]}";
  }

  @Test
  @DisplayName("SC-IMPORT-039 — 5 000 001 valeurs (plus de 5 000 000 jetons) : JSON invalide.")
  void tooManyTokens() {
    refused(zeros(5_000_001).getBytes(StandardCharsets.UTF_8));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — juste sous 5 000 000 jetons : décodé")
  void underTokenBound() {
    Object value = decode(zeros(4_999_000));
    assertThat((List<?>) ((Map<?, ?>) value).get("x")).hasSize(4_999_000);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "",
        "{",
        "12",
        "\"texte\"",
        "null",
        "{}{}",
        "{\"name\":\"\\ud800\"}",
        "{\"name\":\"a\\udc00b\"}",
        "{\"\\ud800\":1}"
      })
  @DisplayName(
      "SC-IMPORT-003 — ce que json_decode refuse (demi-codet isolé compris) : JSON invalide.")
  void invalid(String text) {
    refused(text.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  @DisplayName("SC-IMPORT-003 — octets qui ne sont pas de l'UTF-8 : JSON invalide.")
  void notUtf8() {
    refused(new byte[] {'{', '"', 'a', '"', ':', '"', (byte) 0xC3, '"', '}'});
  }

  @Test
  @DisplayName(
      "SC-IMPORT-003 — comme json_decode : doublon de clé (le dernier), flottants exacts, paire UTF-16")
  void phpSemantics() {
    assertThat(decode("{\"a\":1,\"a\":16384.0000000000000001,\"b\":\"\\ud83d\\ude00\"}"))
        .isEqualTo(Map.of("a", new BigDecimal("16384.0000000000000001"), "b", "😀"));
  }
}
