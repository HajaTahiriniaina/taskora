package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-ATTACH-007 (A-ATT-13 point 1) — {@code PhpUrlPath.rawUrlDecode} : décodage des {@code %xx}
 * comme {@code rawurldecode} de PHP, en une seule passe ; {@code +} reste {@code +} ; un {@code %}
 * mal formé reste tel quel. La clé décodée passe ensuite par {@code KeyPattern.matches}.
 */
class PhpUrlPathRawDecodeTest {

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "abc|abc",
        "%78.pdf|x.pdf",
        "a%2Fb|a/b",
        "a%2fb|a/b",
        "2026%2F11|2026/11",
        "a+b|a+b",
        "a%20b|a b",
        "%41%42|AB",
        "%25|%",
        "%2541|%41",
        "%C3%A9|é",
        "100%|100%",
        "%zz|%zz",
        "%4|%4",
        "%4z|%4z",
        "%%41|%A"
      })
  @DisplayName("SC-ATTACH-007 — rawurldecode : une passe, + conservé, % mal formé conservé")
  void decodes(String raw, String expected) {
    assertThat(PhpUrlPath.rawUrlDecode(raw)).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-ATTACH-007 — rawurldecode : chaîne vide inchangée")
  void empty() {
    assertThat(PhpUrlPath.rawUrlDecode("")).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-007 — rawurldecode : %0A et %00 deviennent les caractères de contrôle")
  void controlCharacters() {
    assertThat(PhpUrlPath.rawUrlDecode("x.pdf%0A")).isEqualTo("x.pdf\n");
    assertThat(PhpUrlPath.rawUrlDecode("x%00.pdf")).isEqualTo("x\0.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-007 — après décodage, %2F donne une clé valide mais %2e%2e, %0A final et la"
          + " double barre donnent une clé hors motif")
  void decodedKeysAreGuardedByKeyPattern() {
    String hex = "0123456789abcdef0123456789abcdef";
    assertThat(KeyPattern.matches(PhpUrlPath.rawUrlDecode("2026%2F11%2F" + hex + "%2Fx.pdf")))
        .isTrue();
    assertThat(KeyPattern.matches(PhpUrlPath.rawUrlDecode("2026/11/" + hex + "/%2e%2e"))).isFalse();
    assertThat(KeyPattern.matches(PhpUrlPath.rawUrlDecode("2026/11/" + hex + "/x.pdf%0A")))
        .isFalse();
    assertThat(KeyPattern.matches(PhpUrlPath.rawUrlDecode("2026//11/" + hex + "/x.pdf"))).isFalse();
  }
}
