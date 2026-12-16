package com.taskora.attachment.domain.model;

import java.util.Optional;

/** Règle pure des miniatures (A-ATT-21 point 1, AF20). Squelette de T2. */
public final class ThumbnailRule {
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
    throw new UnsupportedOperationException("T2 : ThumbnailRule.plan");
  }
}
