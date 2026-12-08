package com.taskora.attachment.domain.model;

import java.util.Optional;

/**
 * Type détecté sur le contenu et règles de parité de {@code Uploads} (A-ATT-3 point 2) : table
 * {@code IMAGES} et image valide seulement si l'en-tête est lisible.
 */
public final class DetectedContent {
  private DetectedContent() {}

  /**
   * Construit le résultat d'une détection.
   *
   * @param mime type détecté ({@code application/octet-stream} à défaut)
   * @param dimensions résultat de {@link ImageHeaderProbe#probe}
   * @return contenu détecté
   */
  public static DetectedContent of(String mime, Optional<ImageDimensions> dimensions) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Type détecté.
   *
   * @return type MIME
   */
  public String mime() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Image reconnue : type de la table {@code IMAGES} et en-tête lisible.
   *
   * @return vrai pour une image
   */
  public boolean image() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Extension forcée d'une image ({@code png}, {@code jpg}, {@code gif}, {@code webp}).
   *
   * @return extension, ou vide si le type n'est pas une image de la table
   */
  public Optional<String> imageExtension() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
