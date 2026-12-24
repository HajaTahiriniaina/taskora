package com.taskora.imports.domain.trello;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-039 — la troncature reste {@code mb_substr($s, 0, n)} : on compte des points de code,
 * une paire de substitution en vaut un, un substitut isolé aussi (relevé sur PHP 8.4). PHP refuse
 * ces substituts dès {@code json_decode} : seul le compte est comparable, le caractère est gardé.
 */
class PhpStringPrefixTest {
  /** U+1D11E, hors du plan de base : deux unités UTF-16. */
  private static final String CLEF = "\uD834\uDD1E";

  private static final String HIGH = "\uD800";
  private static final String LOW = "\uDC00";

  static Stream<Arguments> cuts() {
    String a253 = "a".repeat(253);
    String a254 = "a".repeat(254);
    String clefs = CLEF.repeat(254);
    return Stream.of(
        Arguments.of("vide", "", 255, ""),
        Arguments.of("longueur nulle", "€abc", 0, ""),
        Arguments.of("plus court", "€" + CLEF, 255, "€" + CLEF),
        Arguments.of("exactement 255 hors BMP", CLEF.repeat(255), 255, CLEF.repeat(255)),
        Arguments.of("256 hors BMP", CLEF.repeat(256), 255, CLEF.repeat(255)),
        Arguments.of("paire à la limite", a254 + CLEF + "b", 255, a254 + CLEF),
        Arguments.of("paire après la limite", a254 + "b" + CLEF, 255, a254 + "b"),
        Arguments.of("substitut haut à la limite", a254 + HIGH + "b", 255, a254 + HIGH),
        Arguments.of("substitut bas à la limite", a254 + LOW + "b", 255, a254 + LOW),
        Arguments.of("deux hauts", a253 + HIGH + HIGH + "b", 255, a253 + HIGH + HIGH),
        Arguments.of("paire inversée", a253 + LOW + HIGH + "b", 255, a253 + LOW + HIGH),
        Arguments.of("haut puis paire", a253 + HIGH + CLEF + "b", 255, a253 + HIGH + CLEF),
        Arguments.of("haut final", a254 + HIGH, 255, a254 + HIGH),
        Arguments.of("substituts seuls", HIGH.repeat(300), 255, HIGH.repeat(255)),
        Arguments.of("après 254 paires", clefs + HIGH + CLEF, 255, clefs + HIGH));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cuts")
  @DisplayName("SC-IMPORT-039 — préfixe identique à PHP à la limite")
  void sameCutAsPhp(String what, String value, int length, String expected) {
    assertThat(PhpString.prefix(value, length)).isEqualTo(expected);
  }
}
