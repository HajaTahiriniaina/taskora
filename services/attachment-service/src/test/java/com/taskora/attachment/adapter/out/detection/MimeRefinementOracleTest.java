package com.taskora.attachment.adapter.out.detection;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.domain.model.MimeRefinement;
import com.taskora.attachment.support.PhpOracle;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * Q-T0-1 = b (A-ATT-16 point 3) — pour chaque fichier du corpus, {@code
 * refine(TikaContentTypeDetector.detect(f), extension finale du nom)} égale {@code finfo} (O4), sauf
 * {@link #REMAINING_DIVERGENCES}, qui ne peut que <b>raccourcir</b> {@code
 * ContentSniffingOracleTest.TYPE_DIVERGENCES} (attendu : {@code vide.bin}, libmagic {@code
 * application/x-empty}). {@code TikaContentTypeDetector} reste inchangé.
 */
class MimeRefinementOracleTest {
  /** Écarts restants après affinage : vide.bin seul (libmagic {@code application/x-empty}). */
  static final Map<String, String> REMAINING_DIVERGENCES =
      Map.of("vide.bin", "application/octet-stream");

  private final TikaContentTypeDetector detector = new TikaContentTypeDetector();

  static Stream<Arguments> corpus() {
    return PhpOracle.results("t0-sniff.json").stream()
        .map(r -> Arguments.of(r.get("file").asString(), r));
  }

  private static String finalExtension(String file) {
    int dot = file.lastIndexOf('.');
    return dot < 0 ? "" : file.substring(dot + 1);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("corpus")
  @DisplayName("Q-T0-1 — affinage du type de Tika identique à finfo (O4) sur tout le corpus")
  void refinedLikeFinfo(String file, JsonNode oracle) {
    String refined =
        MimeRefinement.refine(detector.detect(PhpOracle.corpus(file)), finalExtension(file));
    String finfo = oracle.get("finfo").asString();
    assertThat(refined).isEqualTo(REMAINING_DIVERGENCES.getOrDefault(file, finfo));
  }

  @Test
  @DisplayName(
      "Q-T0-1 — REMAINING_DIVERGENCES ⊂ TYPE_DIVERGENCES, et seul vide.bin reste (xlsx, docx, json,"
          + " mp4 sont résolus par l'affinage)")
  void remainingIsSubsetOfT0Divergences() {
    assertThat(ContentSniffingOracleTest.TYPE_DIVERGENCES.keySet())
        .containsAll(REMAINING_DIVERGENCES.keySet());
    assertThat(REMAINING_DIVERGENCES.keySet()).isEqualTo(Set.of("vide.bin"));
    assertThat(ContentSniffingOracleTest.TYPE_DIVERGENCES.keySet())
        .containsExactlyInAnyOrder(
            "classeur.xlsx", "document.docx", "donnees.json", "vide.bin", "video.mp4");
  }

  @Test
  @DisplayName(
      "Q-T0-1 — TikaContentTypeDetector inchangé : toujours le type brut de Tika (x-tika-ooxml,"
          + " text/plain pour .json, video/quicktime pour .mp4)")
  void detectorStillReturnsRawTikaTypes() {
    assertThat(detector.detect(PhpOracle.corpus("document.docx")))
        .isEqualTo("application/x-tika-ooxml");
    assertThat(detector.detect(PhpOracle.corpus("donnees.json"))).isEqualTo("text/plain");
    assertThat(detector.detect(PhpOracle.corpus("video.mp4"))).isEqualTo("video/quicktime");
  }
}
