package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Mineur 7 d'A-ATT-12 (S8786, expression de {@code PhpUrlPath}) — temps borné : une URL de 8 Kio
 * faite de {@code a:} répétés se traite en moins de 100 ms, une de 64 Kio en moins d'une seconde.
 * Le service de {@code /uploads} exposera cette fonction à n'importe qui (E5). Chaque cas est
 * précédé d'un échauffement (chargement de classe, compilation à chaud) ; aucun sleep.
 */
class PhpUrlPathBoundedTimeTest {
  private static final int KIO_8 = 8 * 1024;
  private static final int KIO_64 = 64 * 1024;

  static Stream<Arguments> shapes() {
    return Stream.of(
        Arguments.of(
            "a: répétés", (java.util.function.IntFunction<String>) n -> "a:".repeat(n / 2)),
        Arguments.of(": répétés", (java.util.function.IntFunction<String>) ":"::repeat),
        Arguments.of("a puis :", (java.util.function.IntFunction<String>) n -> "a".repeat(n) + ":"),
        Arguments.of(
            "// puis @ répétés",
            (java.util.function.IntFunction<String>) n -> "//" + "@".repeat(n)),
        Arguments.of(
            "http:// puis a: répétés",
            (java.util.function.IntFunction<String>) n -> "http://" + "a:".repeat(n / 2)),
        Arguments.of(
            "a:1 répétés", (java.util.function.IntFunction<String>) n -> "a:1".repeat(n / 3)),
        Arguments.of(
            "/uploads/ puis a: répétés",
            (java.util.function.IntFunction<String>) n -> "/uploads/" + "a:".repeat(n / 2)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("shapes")
  @DisplayName(
      "Mineur 7 (SC-ATTACH-007) — PhpUrlPath.of : 8 Kio en moins de 100 ms, 64 Kio en moins de 1 s")
  void boundedTime(String name, java.util.function.IntFunction<String> shape) {
    for (int i = 0; i < 20; i++) {
      PhpUrlPath.of(shape.apply(256));
    }
    String small = shape.apply(KIO_8);
    assertTimeoutPreemptively(
        Duration.ofMillis(100), () -> assertThat(PhpUrlPath.of(small)).isNotNull());
    String large = shape.apply(KIO_64);
    assertTimeoutPreemptively(
        Duration.ofSeconds(1), () -> assertThat(PhpUrlPath.of(large)).isNotNull());
  }

  @Test
  @DisplayName(
      "Mineur 7 (SC-ATTACH-007) — KeyPattern.fromUrl : 8 Kio de « a: » en moins de 100 ms (chemin"
          + " complet de keyFromUrl)")
  void keyFromUrlBounded() {
    for (int i = 0; i < 20; i++) {
      KeyPattern.fromUrl("a:".repeat(128));
    }
    String url = "a:".repeat(KIO_8 / 2);
    assertTimeoutPreemptively(
        Duration.ofMillis(100), () -> assertThat(KeyPattern.fromUrl(url)).isEmpty());
  }
}
