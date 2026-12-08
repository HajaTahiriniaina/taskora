package com.taskora.attachment.domain.model;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

/**
 * {@code getimagesize} de PHP 8.4 ({@code ext/standard/image.c}) pour PNG, GIF, JPEG et WebP,
 * en-têtes seulement, sans décompression (A-ATT-3 point 2).
 */
public final class ImageHeaderProbe {
  private ImageHeaderProbe() {}

  /**
   * Lit les dimensions dans l'en-tête.
   *
   * @param in flux positionné au début du fichier (non fermé)
   * @return dimensions, ou vide si {@code getimagesize} échouerait
   * @throws IOException lecture impossible
   */
  public static Optional<ImageDimensions> probe(InputStream in) throws IOException {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
