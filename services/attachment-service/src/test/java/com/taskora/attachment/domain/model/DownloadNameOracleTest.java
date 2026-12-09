package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import java.time.LocalDateTime;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-030 — nom de téléchargement de {@code /uploads/{key}} : expression {@code match} de
 * {@code AttachmentRepository::downloadName} (extraite et exécutée, O11), puis {@code
 * basename($key)} sans ligne. La ligne est trouvée par une requête insensible à la casse ; la
 * comparaison stricte de PHP envoie alors une clé de casse différente dans la branche {@code .webp}
 * (C-AF17).
 */
class DownloadNameOracleTest {

  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-download-name.json").stream()
        .map(r -> Arguments.of(r.get("kind").asString(), r.get("key").asString(), r));
  }

  private static AttachmentRow row(JsonNode r) {
    return new AttachmentRow(
        1L,
        100L,
        null,
        null,
        r.get("name").asString(),
        r.get("storageKey").asString(),
        "application/octet-stream",
        1L,
        r.get("thumbKey").isNull() ? null : r.get("thumbKey").asString(),
        r.get("previewKey").isNull() ? null : r.get("previewKey").asString(),
        LocalDateTime.of(2026, 11, 1, 12, 0),
        null);
  }

  @ParameterizedTest(name = "[{index}] {0} {1}")
  @MethodSource("cases")
  @DisplayName(
      "SC-ATTACH-030 — O11 : original → nom ; aperçu → <nom sans extension>.pdf ; miniature ou"
          + " casse différente → .webp ; aucune ligne → dernier segment de la clé")
  void likeDownloadName(String kind, String key, JsonNode oracle) {
    JsonNode r = oracle.get("row");
    AttachmentRow row = r == null || r.isNull() ? null : row(r);
    assertThat(DownloadName.of(row, key)).isEqualTo(PhpOracle.str(PhpOracle.value(oracle)));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-030 — le jeu D couvre archive.tar.gz, .htaccess, Rapport, Échéancier été.xlsx, la"
          + " casse différente et les clés inconnues")
  void coverage() {
    assertThat(
            PhpOracle.results("t0-download-name.json").stream().map(r -> r.get("kind").asString()))
        .contains("original", "casse", "miniature", "apercu", "aucune-ligne");
    assertThat(
            PhpOracle.results("t0-download-name.json").stream()
                .filter(r -> r.get("row") != null && !r.get("row").isNull())
                .map(r -> r.get("row").get("name").asString()))
        .contains("archive.tar.gz", ".htaccess", "Rapport", "Échéancier été.xlsx");
  }
}
