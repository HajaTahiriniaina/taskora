package com.taskora.attachment.adapter.out.detection;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.domain.model.DetectedContent;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.domain.model.StorageKeyFactory;
import com.taskora.attachment.support.PhpOracle;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-023 — détection sur le contenu : {@link TikaContentTypeDetector} (contenu seul, sans le
 * nom), puis {@link ImageHeaderProbe}, puis {@link DetectedContent}, sur chaque fichier du corpus,
 * contre O4 ({@code finfo} + {@code getimagesize}) et O3 ({@code storeLocal}).
 *
 * <p>0 écart d'extension finale et d'{@code image} ; type identique pour les types affichables
 * (images, PDF) ; les autres écarts de type sont listés dans {@link #TYPE_DIVERGENCES} (DV-7,
 * D-ATT-9 = a), relus par Paul.
 */
class ContentSniffingOracleTest {

  /**
   * DV-7 : fichier du corpus → type attendu de Tika (tika-core 4.2.0, détection sur le contenu
   * seul), quand il diffère de libmagic ({@code finfo}). Valeurs relevées le 08/12/2026 en
   * exécutant tika-core 4.2.0 ({@code DefaultDetector}, {@code TikaInputStream} sans nom ; même
   * résultat par {@code new Tika().detect(InputStream)}) sur le corpus, dans un conteneur jetable
   * sans réseau. Aucun type affichable (image, PDF) n'y figure. À relire par Paul (critère de
   * sortie 2).
   */
  static final Map<String, String> TYPE_DIVERGENCES =
      Map.of(
          "classeur.xlsx", "application/x-tika-ooxml",
          "document.docx", "application/x-tika-ooxml",
          "donnees.json", "text/plain",
          "vide.bin", "application/octet-stream",
          "video.mp4", "video/quicktime");

  private static final Set<String> DISPLAYABLE =
      Set.of("image/png", "image/jpeg", "image/gif", "image/webp", "application/pdf");

  private final TikaContentTypeDetector detector = new TikaContentTypeDetector();

  static Stream<Arguments> corpus() {
    return PhpOracle.results("t0-sniff.json").stream()
        .map(r -> Arguments.of(r.get("file").asString(), r));
  }

  private static Optional<ImageDimensions> probe(Path file) throws IOException {
    try (InputStream in = Files.newInputStream(file)) {
      return ImageHeaderProbe.probe(in);
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("corpus")
  @DisplayName(
      "SC-ATTACH-023 — O4 : type identique à finfo pour les images et le PDF ; écart listé dans"
          + " TYPE_DIVERGENCES sinon")
  void typeLikeFinfo(String file, JsonNode oracle) {
    String finfo = oracle.get("finfo").asString();
    String actual = detector.detect(PhpOracle.corpus(file));
    if (DISPLAYABLE.contains(finfo) || DISPLAYABLE.contains(actual)) {
      assertThat(actual).as("type affichable : aucun écart permis").isEqualTo(finfo);
    } else {
      assertThat(actual).isEqualTo(TYPE_DIVERGENCES.getOrDefault(file, finfo));
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("corpus")
  @DisplayName(
      "SC-ATTACH-023 — extension finale et drapeau image identiques à Uploads::storeLocal (O3),"
          + " pour chaque fichier du corpus, sous chaque nom d'origine")
  void extensionAndImageNeverDiverge(String file, JsonNode sniff) throws IOException {
    Path path = PhpOracle.corpus(file);
    DetectedContent content = DetectedContent.of(detector.detect(path), probe(path));
    boolean phpImage = sniff.get("getimagesize").isArray();
    assertThat(content.image()).as("image").isEqualTo(phpImage);
    int checked = 0;
    for (JsonNode r : PhpOracle.results("t0-store-local.json")) {
      if (!r.get("file").asString().equals(file) || PhpOracle.isBinary(r.get("input"))) {
        continue;
      }
      JsonNode v = PhpOracle.value(r);
      String tail = PhpOracle.str(v.get("keyTail"));
      String expectedExt = tail.contains(".") ? tail.substring(tail.lastIndexOf('.') + 1) : "";
      StorageKeyFactory.NewObject created =
          StorageKeyFactory.create(
              PhpOracle.str(r.get("input")),
              content,
              PhpOracle.HEX,
              YearMonth.of(2026, 12),
              new IcuAsciiSlugger());
      assertThat(created.ext()).as("extension sous « %s »", r.get("input")).isEqualTo(expectedExt);
      assertThat(created.image()).isEqualTo(v.get("image").asBoolean());
      checked++;
    }
    assertThat(checked).as("fichier couvert par O3").isPositive();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-023 — faux contenus : JPEG renommé .png, PDF renommé .jpg, HTML renommé .pdf et"
          + " GIF renommé .webp sont détectés sur le contenu, pas sur le nom")
  void contentNotName() {
    assertThat(detector.detect(PhpOracle.corpus("jpeg-renomme.png"))).isEqualTo("image/jpeg");
    assertThat(detector.detect(PhpOracle.corpus("pdf-renomme.jpg"))).isEqualTo("application/pdf");
    assertThat(detector.detect(PhpOracle.corpus("html-renomme.pdf")))
        .isNotEqualTo("application/pdf");
    assertThat(detector.detect(PhpOracle.corpus("gif-renomme.webp"))).isEqualTo("image/gif");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-023 — fichier illisible : application/octet-stream, jamais nul ni exception")
  void unreadableFile() {
    assertThat(detector.detect(Path.of("/nonexistent/attachment-test/absent.bin")))
        .isEqualTo("application/octet-stream");
  }

  @Test
  @DisplayName("SC-ATTACH-023 — TYPE_DIVERGENCES ne contient aucun fichier du corpus affichable")
  void divergencesNeverDisplayable() {
    for (JsonNode r : PhpOracle.results("t0-sniff.json")) {
      if (DISPLAYABLE.contains(r.get("finfo").asString())) {
        assertThat(TYPE_DIVERGENCES).doesNotContainKey(r.get("file").asString());
      }
    }
    assertThat(TYPE_DIVERGENCES.values()).noneMatch(DISPLAYABLE::contains);
  }
}
