package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-046 — encodage des données de l'activité ({@code {"name":…}}) par {@link
 * PhpJsonEncoder}, comme le type {@code json} de Doctrine ({@code json_encode} par défaut : Unicode
 * échappé en minuscules, {@code /} échappé en {@code \/}). L'entrée correspondante de l'oracle PHP
 * n'existe pas (l'oracle de T0 couvre {@code PhpJsonEncoder} ; l'activité est vérifiée dans la
 * table par {@code AttachmentWriteTransactionIT} et contre Symfony par {@code
 * T2MirrorCompatibilityTest}) : valeurs écrites de PHP 8, vert dès l'étape 1 (justifié).
 */
class ActivityEncodingTest {
  private static String data(String name) {
    return PhpJsonEncoder.encode(Map.of("name", name));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — Échéancier été.pdf → {\"name\":\"\\u00c9ch\\u00e9ancier \\u00e9t\\u00e9.pdf\"}")
  void accents() {
    assertThat(data("Échéancier été.pdf"))
        .isEqualTo("{\"name\":\"\\u00c9ch\\u00e9ancier \\u00e9t\\u00e9.pdf\"}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — « / » est échappé en « \\/ », les guillemets en \\\" et l'antislash en \\\\")
  void slashesAndQuotes() {
    assertThat(data("Plan/été.pdf")).isEqualTo("{\"name\":\"Plan\\/\\u00e9t\\u00e9.pdf\"}");
    assertThat(data("a\"b\\c")).isEqualTo("{\"name\":\"a\\\"b\\\\c\"}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-046 — caractères hors plan multilingue de base : paires de substitution en minuscules")
  void supplementaryPlane() {
    assertThat(data("fête 🎉.txt")).isEqualTo("{\"name\":\"f\\u00eate \\ud83c\\udf89.txt\"}");
  }
}
