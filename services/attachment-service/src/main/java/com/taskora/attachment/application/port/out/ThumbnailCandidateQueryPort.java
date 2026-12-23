package com.taskora.attachment.application.port.out;

import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Ligne lue pour la miniature, sans contrôle de corbeille ni d'appartenance (T4). Squelette. */
public interface ThumbnailCandidateQueryPort {
  /**
   * Lit la ligne.
   *
   * @param attachmentId pièce jointe
   * @return ligne, ou vide si elle n'existe pas
   */
  Optional<Candidate> findForThumbnail(int attachmentId);

  /**
   * Colonnes utiles.
   *
   * @param storageKey clé de l'original (peut être hors motif)
   * @param mimeType type enregistré
   * @param thumbKey clé de miniature enregistrée
   */
  record Candidate(String storageKey, String mimeType, @Nullable String thumbKey) {}
}
