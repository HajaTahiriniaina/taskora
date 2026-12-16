package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-005 — règle pure des miniatures (A-ATT-21 point 1) : aucune miniature au-delà de 60 Mpx
 * ou pour une image de 640 px au plus et de moins de 200 000 octets ; dimensions {@code max(1,
 * round(côté × min(1, 640 / max(w, h))))} après orientation (3, 6, 8 seulement, JPEG seulement).
 */
class ThumbnailRuleTest {
  private static final int GIF = 1;
  private static final int JPEG = 2;
  private static final int PNG = 3;
  private static final int WEBP = 18;

  private static ImageDimensions dims(int w, int h, int type) {
    return new ImageDimensions(w, h, type);
  }

  private static void assertSize(Optional<ThumbnailPlan> plan, int w, int h) {
    assertThat(plan).isPresent();
    assertThat(new int[] {plan.get().width(), plan.get().height()}).containsExactly(w, h);
  }

  static Stream<Arguments> sizes() {
    return Stream.of(
        Arguments.of(4000, 3000, JPEG, 1, 640, 480),
        Arguments.of(4000, 3000, JPEG, 6, 480, 640),
        Arguments.of(4000, 3000, JPEG, 8, 480, 640),
        Arguments.of(4000, 3000, JPEG, 3, 640, 480),
        Arguments.of(700, 10, PNG, 1, 640, 9),
        Arguments.of(641, 10, PNG, 1, 640, 10),
        Arguments.of(1000, 333, PNG, 1, 640, 213),
        Arguments.of(1280, 7, PNG, 1, 640, 4),
        Arguments.of(1, 5000, PNG, 1, 1, 640),
        Arguments.of(5000, 1, GIF, 1, 640, 1),
        Arguments.of(10, 20_000, WEBP, 1, 1, 640),
        Arguments.of(1000, 500, JPEG, 8, 320, 640));
  }

  @ParameterizedTest(name = "{0} × {1} type {2} orientation {3} → {4} × {5}")
  @MethodSource("sizes")
  @DisplayName(
      "SC-ATTACH-005 — dimensions de la miniature : côté le plus long ramené à 640, arrondi, au moins 1, après orientation")
  void targetSizes(int w, int h, int type, int orientation, int tw, int th) {
    assertSize(ThumbnailRule.plan(dims(w, h, type), 1_000_000, orientation), tw, th);
  }

  @ParameterizedTest(name = "orientation {0} ignorée")
  @org.junit.jupiter.params.provider.ValueSource(ints = {0, 1, 2, 4, 5, 7, 9, 255, 65535})
  @DisplayName(
      "SC-ATTACH-005 — orientations autres que 3, 6 et 8 ignorées comme PHP : JPEG 4000 × 3000 → 640 × 480")
  void otherOrientationsIgnored(int orientation) {
    assertSize(ThumbnailRule.plan(dims(4000, 3000, JPEG), 1_000_000, orientation), 640, 480);
  }

  @ParameterizedTest(name = "{0}")
  @org.junit.jupiter.params.provider.ValueSource(ints = {PNG, GIF, WEBP})
  @DisplayName(
      "SC-ATTACH-005 — l'orientation EXIF ne s'applique qu'aux JPEG : PNG, GIF et WebP 4000 × 3000 restent 640 × 480")
  void orientationOnlyForJpeg(int type) {
    assertSize(ThumbnailRule.plan(dims(4000, 3000, type), 1_000_000, 6), 640, 480);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — PNG 300 × 200 de moins de 200 000 octets : aucune miniature ; 199 999 aussi")
  void smallLightImage() {
    assertThat(ThumbnailRule.plan(dims(300, 200, PNG), 3_000, 1)).isEmpty();
    assertThat(ThumbnailRule.plan(dims(300, 200, PNG), 199_999, 1)).isEmpty();
    assertThat(ThumbnailRule.plan(dims(640, 640, PNG), 199_999, 1)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — image de 640 px au plus mais de 200 000 octets ou plus : miniature de même taille (le seuil est inclus)")
  void smallHeavyImage() {
    assertSize(ThumbnailRule.plan(dims(300, 200, PNG), 200_000, 1), 300, 200);
    assertSize(ThumbnailRule.plan(dims(640, 640, PNG), 5_000_000, 1), 640, 640);
    assertSize(ThumbnailRule.plan(dims(600, 600, JPEG), 250_000, 6), 600, 600);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — 641 px de large, même léger : miniature (le seuil de 640 px est exclu)")
  void justOverSixHundredForty() {
    assertSize(ThumbnailRule.plan(dims(641, 1, PNG), 100, 1), 640, 1);
    assertSize(ThumbnailRule.plan(dims(1, 641, PNG), 100, 1), 1, 640);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — plus de 60 000 000 pixels : aucune miniature (60 000 000 exactement accepté), sans dépassement d'entier")
  void megapixelLimit() {
    assertSize(ThumbnailRule.plan(dims(10_000, 6_000, JPEG), 5_000_000, 1), 640, 384);
    assertThat(ThumbnailRule.plan(dims(10_000, 6_001, JPEG), 5_000_000, 1)).isEmpty();
    assertThat(ThumbnailRule.plan(dims(10_000, 7_000, PNG), 45, 1)).isEmpty();
    assertThat(ThumbnailRule.plan(dims(70_000, 70_000, PNG), 45, 1)).isEmpty();
    assertThat(ThumbnailRule.plan(dims(65_535, 65_535, JPEG), 1_000_000, 6)).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-005 — le plan rend l'orientation appliquée (1 quand elle est ignorée)")
  void planCarriesOrientation() {
    assertThat(ThumbnailRule.plan(dims(4000, 3000, JPEG), 1_000_000, 6).orElseThrow().orientation())
        .isEqualTo(6);
    assertThat(ThumbnailRule.plan(dims(4000, 3000, JPEG), 1_000_000, 5).orElseThrow().orientation())
        .isEqualTo(1);
    assertThat(ThumbnailRule.plan(dims(4000, 3000, PNG), 1_000_000, 6).orElseThrow().orientation())
        .isEqualTo(1);
  }
}
