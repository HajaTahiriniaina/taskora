package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-023 — {@link ImageHeaderProbe} reproduit {@code getimagesize} de PHP 8.4 sur les
 * en-têtes seulement (PNG, GIF, JPEG, WebP), contre l'oracle O4 ({@code t0-sniff.json}).
 */
class ImageHeaderProbeTest {

  static Stream<Arguments> corpus() {
    return PhpOracle.results("t0-sniff.json").stream()
        .map(r -> Arguments.of(r.get("file").asString(), r.get("getimagesize")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("corpus")
  @DisplayName(
      "SC-ATTACH-023 — O4 : dimensions et type d'image identiques à getimagesize (faux → vide)")
  void likeGetimagesize(String file, JsonNode expected) throws IOException {
    Optional<ImageDimensions> actual;
    try (InputStream in = Files.newInputStream(PhpOracle.corpus(file))) {
      actual = ImageHeaderProbe.probe(in);
    }
    if (expected.isArray()) {
      assertThat(actual)
          .contains(
              new ImageDimensions(
                  expected.get(0).asInt(), expected.get(1).asInt(), expected.get(2).asInt()));
    } else {
      assertThat(actual).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-023 — PNG tronqué après IHDR : image valide (33 × 17) ; tronqué dans IHDR : vide")
  void truncatedPng() throws IOException {
    try (InputStream in = Files.newInputStream(PhpOracle.corpus("png-tronque-apres-ihdr.png"))) {
      assertThat(ImageHeaderProbe.probe(in)).contains(new ImageDimensions(33, 17, 3));
    }
    try (InputStream in = Files.newInputStream(PhpOracle.corpus("png-tronque-dans-ihdr.png"))) {
      assertThat(ImageHeaderProbe.probe(in)).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-023 — PNG géant (10 000 × 7 000) : en-tête lu sans décompression ni allocation de"
          + " l'image")
  void giantPngHeaderOnly() throws IOException {
    try (InputStream in = Files.newInputStream(PhpOracle.corpus("png-geant.png"))) {
      assertThat(ImageHeaderProbe.probe(in)).contains(new ImageDimensions(10000, 7000, 3));
    }
  }

  @Test
  @DisplayName("SC-ATTACH-023 — flux vide ou de quelques octets : vide, sans exception")
  void emptyOrTiny() throws IOException {
    assertThat(ImageHeaderProbe.probe(new ByteArrayInputStream(new byte[0]))).isEmpty();
    assertThat(ImageHeaderProbe.probe(new ByteArrayInputStream(new byte[] {(byte) 0x89, 'P'})))
        .isEmpty();
    assertThat(ImageHeaderProbe.probe(new ByteArrayInputStream("GIF8".getBytes()))).isEmpty();
  }
}
