package com.taskora.attachment.domain.model;

import java.util.Optional;

/** Règle pure des miniatures (A-ATT-21 point 1, AF20). */
public final class ThumbnailRule {
  private static final int SIZE = 640;
  private static final long MAX_PIXELS = 60_000_000L;
  private static final long LIGHT_BYTES = 200_000L;
  private static final int JPEG = 2;

  private ThumbnailRule() {}

  /**
   * Décide de la miniature.
   *
   * @param dimensions dimensions de l'en-tête, avant orientation
   * @param fileSize taille du fichier en octets
   * @param exifOrientation valeur EXIF brute (1 si absente), prise en compte pour les JPEG
   *     seulement
   * @return plan, ou vide si aucune miniature ne doit être produite
   */
  public static Optional<ThumbnailPlan> plan(
      ImageDimensions dimensions, long fileSize, int exifOrientation) {
    int w = dimensions.width();
    int h = dimensions.height();
    if (w <= 0 || h <= 0 || (long) w * h > MAX_PIXELS) {
      return Optional.empty();
    }
    if (Math.max(w, h) <= SIZE && fileSize < LIGHT_BYTES) {
      return Optional.empty();
    }
    int orientation =
        dimensions.imageType() == JPEG
                && (exifOrientation == 3 || exifOrientation == 6 || exifOrientation == 8)
            ? exifOrientation
            : 1;
    boolean quarterTurn = orientation == 6 || orientation == 8;
    int rw = quarterTurn ? h : w;
    int rh = quarterTurn ? w : h;
    double ratio = Math.min(1.0, (double) SIZE / Math.max(rw, rh));
    return Optional.of(
        new ThumbnailPlan(
            (int) Math.max(1L, Math.round(rw * ratio)),
            (int) Math.max(1L, Math.round(rh * ratio)),
            orientation));
  }
}
