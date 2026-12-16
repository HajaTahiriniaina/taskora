package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.ThumbnailPlan;
import java.nio.file.Path;
import java.util.Optional;

/** Génération de la miniature WebP (A-ATT-21). Squelette de T2. */
public interface ThumbnailGeneratorPort {
  /**
   * Produit la miniature.
   *
   * @param source image locale
   * @param plan dimensions et orientation
   * @return fichier WebP temporaire, vide en cas d'échec
   */
  Optional<Path> generate(Path source, ThumbnailPlan plan);
}
