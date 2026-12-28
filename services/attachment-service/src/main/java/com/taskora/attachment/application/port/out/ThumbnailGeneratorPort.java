package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.ThumbnailPlan;
import java.nio.file.Path;
import java.time.Duration;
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

  /**
   * Comme {@link #generate(Path, ThumbnailPlan)}, avec une attente d'un décodeur bornée par
   * l'appelant (A-ATT-27 point 3) ; un décodage commencé n'est pas interrompu.
   *
   * @param source image locale
   * @param plan dimensions et orientation
   * @param attenteMax attente maximale d'un décodeur ; nulle, seul un décodeur libre tout de suite
   *     est pris
   * @return fichier WebP temporaire, vide en cas d'échec ou d'attente épuisée
   */
  default Optional<Path> generate(Path source, ThumbnailPlan plan, Duration attenteMax) {
    return generate(source, plan);
  }
}
