package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-047 (DV-15) et SC-ATTACH-011 — renommage corrigé : {@code /}, {@code \} et NUL retirés
 * <b>avant</b> le {@code trim}, puis la parité de {@link RenameRule} (conversion {@code (string)},
 * {@code trim}, troncature à 255 points de code, extension ajoutée puis retronquée). La règle de
 * parité de T0 reste testée telle quelle par {@code RenameRuleOracleTest}.
 */
class RenameRuleCorrectedTest {
  private static final RenameResult REQUIRED =
      new RenameResult.Rejected("Le champ \"name\" est obligatoire.");

  static java.util.stream.Stream<Arguments> corrected() {
    return java.util.stream.Stream.of(
        Arguments.of("rapport.pdf", "a/b", "ab.pdf"),
        Arguments.of("rapport.pdf", "a\\b.docx", "ab.docx"),
        Arguments.of("rapport.pdf", "x\u0000y", "xy.pdf"),
        Arguments.of("rapport.pdf", "/etc/passwd", "etcpasswd.pdf"),
        Arguments.of("rapport.pdf", " / a / ", "a.pdf"),
        Arguments.of("rapport", "a/b", "ab"),
        Arguments.of("rapport.pdf", "a/b.c", "ab.c"),
        Arguments.of("rapport.pdf", "\\\\serveur\\partage", "serveurpartage.pdf"),
        Arguments.of("rapport.pdf", "/".repeat(300) + "x".repeat(300), "x".repeat(255)));
  }

  @ParameterizedTest(name = "« {0} » ← « {1} » = « {2} »")
  @MethodSource("corrected")
  @DisplayName(
      "SC-ATTACH-047 — barres obliques, antislashs et NUL retirés avant le trim ; l'extension de l'ancien nom est ajoutée")
  void removesSeparators(String oldName, String raw, String expected) {
    assertThat(CorrectedRenameRule.apply(oldName, raw))
        .isEqualTo(new RenameResult.Renamed(expected));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-047 — nom vide après retrait (« / », « \\ », « x » ôté, NUL seul) : refus « Le champ \"name\" est obligatoire. »")
  void emptyAfterRemoval() {
    for (String raw : List.of("/", " \\ ", "///", "\u0000", " / \\ \u0000 ", "", "   ")) {
      assertThat(CorrectedRenameRule.apply("rapport.pdf", raw))
          .as("« %s »", raw)
          .isEqualTo(REQUIRED);
    }
    assertThat(CorrectedRenameRule.apply("rapport.pdf", null)).isEqualTo(REQUIRED);
  }

  static java.util.stream.Stream<Arguments> parity() {
    return java.util.stream.Stream.of(
        Arguments.of("rapport.pdf", "Rapport final"),
        Arguments.of("rapport.pdf", "final.docx"),
        Arguments.of("rapport.pdf", "  espace  "),
        Arguments.of("rapport.pdf", "c".repeat(300)),
        Arguments.of("rapport.pdf", "é".repeat(254) + "ab"),
        Arguments.of("rapport.pdf", "nom."),
        Arguments.of("rapport.pdf", ".cache"),
        Arguments.of("rapport", "sans extension"),
        Arguments.of("archive.tar.gz", "nouveau"),
        Arguments.of("rapport.pdf", 42),
        Arguments.of("rapport.pdf", 1.5),
        Arguments.of("rapport.pdf", true),
        Arguments.of("rapport.pdf", false),
        Arguments.of("rapport.pdf", List.of("a")),
        Arguments.of("rapport.pdf", Map.of("a", "b")),
        Arguments.of("rapport.pdf", "\t\n x \r"));
  }

  @ParameterizedTest(name = "« {0} » ← {1}")
  @MethodSource("parity")
  @DisplayName(
      "SC-ATTACH-011 — hors « / », « \\ » et NUL, la règle corrigée donne exactement le résultat de RenameRule (parité,"
          + " troncature à 255 et extension perdue comprises)")
  void sameAsParityRule(String oldName, Object raw) {
    assertThat(CorrectedRenameRule.apply(oldName, raw)).isEqualTo(RenameRule.apply(oldName, raw));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-011 — 300 caractères : tronqué à 255, l'extension de l'ancien nom est perdue (parité, DV-8)")
  void truncationLosesExtension() {
    assertThat(CorrectedRenameRule.apply("rapport.pdf", "c".repeat(300)))
        .isEqualTo(new RenameResult.Renamed("c".repeat(255)));
  }
}
