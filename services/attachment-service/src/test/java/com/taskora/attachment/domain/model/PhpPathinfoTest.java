package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-021, 029, 030, 031 — primitives PHP (O13) : {@code pathinfo(PATHINFO_EXTENSION)},
 * {@code pathinfo(PATHINFO_FILENAME)}, {@code basename}, {@code trim}, {@code mb_substr($s, 0,
 * 255)}, sur les jeux N et K (A-ATT-4).
 */
class PhpPathinfoTest {

  static Stream<Arguments> primitives() {
    return PhpOracle.results("t0-primitives.json").stream()
        .filter(r -> !PhpOracle.isBinary(r.get("input")))
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")), r));
  }

  @ParameterizedTest(name = "[{index}] « {0} »")
  @MethodSource("primitives")
  @DisplayName(
      "SC-ATTACH-021 — O13 : pathinfo (extension, filename), basename, trim et mb_substr(0, 255)"
          + " identiques à PHP")
  void likePhp(String input, JsonNode oracle) {
    assertThat(PhpPathinfo.extension(input))
        .as("extension")
        .isEqualTo(oracle.get("extension").get("value").asString());
    assertThat(PhpPathinfo.filename(input))
        .as("filename")
        .isEqualTo(oracle.get("filename").get("value").asString());
    assertThat(PhpPathinfo.basename(input))
        .as("basename")
        .isEqualTo(oracle.get("basename").get("value").asString());
    assertThat(PhpString.trim(input))
        .as("trim")
        .isEqualTo(oracle.get("trim").get("value").asString());
    assertThat(PhpString.mbSubstr(input, 0, 255))
        .as("mb_substr")
        .isEqualTo(oracle.get("mbSubstr255").get("value").asString());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-031 — trim de PHP : espace, \\t, \\n, \\r, \\0 et \\x0B seulement (pas"
          + " l'espace insécable)")
  void phpTrimCharacters() {
    assertThat(PhpString.trim(" \t\n\r\0\u000Bnom\u000B\0\r\n\t ")).isEqualTo("nom");
    assertThat(PhpString.trim(" nom ")).isEqualTo(" nom ");
    assertThat(PhpString.trim("\fnom")).isEqualTo("\fnom");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-021 — mb_substr compte en points de code : emoji (paire de substituts) jamais"
          + " coupé")
  void mbSubstrCodePoints() {
    String s = "a".repeat(254) + "🙂" + "b";
    assertThat(PhpString.mbSubstr(s, 0, 255)).isEqualTo("a".repeat(254) + "🙂");
    assertThat(PhpString.mbSubstr("", 0, 255)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-030 — pathinfo : « .htaccess » → extension htaccess, filename vide ;"
          + " « archive.tar.gz » → gz, archive.tar ; « nom. » → extension vide")
  void pathinfoEdgeCases() {
    assertThat(PhpPathinfo.extension(".htaccess")).isEqualTo("htaccess");
    assertThat(PhpPathinfo.filename(".htaccess")).isEmpty();
    assertThat(PhpPathinfo.extension("archive.tar.gz")).isEqualTo("gz");
    assertThat(PhpPathinfo.filename("archive.tar.gz")).isEqualTo("archive.tar");
    assertThat(PhpPathinfo.extension("nom.")).isEmpty();
    assertThat(PhpPathinfo.filename("nom.")).isEqualTo("nom");
    assertThat(PhpPathinfo.basename("a/b/c.txt")).isEqualTo("c.txt");
  }
}
