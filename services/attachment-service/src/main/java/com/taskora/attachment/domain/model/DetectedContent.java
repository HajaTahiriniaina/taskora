package com.taskora.attachment.domain.model;

import java.util.Map;
import java.util.Optional;

/**
 * Type détecté sur le contenu et règles de parité de {@code Uploads} (A-ATT-3 point 2) : table
 * {@code IMAGES} et image valide seulement si l'en-tête est lisible.
 */
public final class DetectedContent {
  /** {@code Uploads::IMAGES} : type → extension forcée. */
  private static final Map<String, String> IMAGES =
      Map.of("image/png", "png", "image/jpeg", "jpg", "image/gif", "gif", "image/webp", "webp");

  private final String mime;
  private final boolean image;

  private DetectedContent(String mime, boolean image) {
    this.mime = mime;
    this.image = image;
  }

  /**
   * Construit le résultat d'une détection.
   *
   * @param mime type détecté ({@code application/octet-stream} à défaut)
   * @param dimensions résultat de {@link ImageHeaderProbe#probe}
   * @return contenu détecté
   */
  public static DetectedContent of(String mime, Optional<ImageDimensions> dimensions) {
    // $image = $imageExt && false !== @getimagesize($path)
    return new DetectedContent(mime, IMAGES.containsKey(mime) && dimensions.isPresent());
  }

  /**
   * Type détecté.
   *
   * @return type MIME
   */
  public String mime() {
    return mime;
  }

  /**
   * Image reconnue : type de la table {@code IMAGES} et en-tête lisible.
   *
   * @return vrai pour une image
   */
  public boolean image() {
    return image;
  }

  /**
   * Extension forcée d'une image ({@code png}, {@code jpg}, {@code gif}, {@code webp}).
   *
   * @return extension, ou vide si le type n'est pas une image de la table
   */
  public Optional<String> imageExtension() {
    return Optional.ofNullable(IMAGES.get(mime));
  }
}
