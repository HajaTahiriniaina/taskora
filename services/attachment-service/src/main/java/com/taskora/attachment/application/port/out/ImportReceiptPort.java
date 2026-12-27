package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.ImportTarget;
import com.taskora.attachment.domain.model.ImportedFile;
import java.util.Optional;

/** Reçus de copie dans {@code attachment.import_file_receipt}. */
public interface ImportReceiptPort {
  /**
   * Reçu d'un fichier.
   *
   * @param fileId ligne de la file
   * @return reçu, ou vide
   */
  Optional<Receipt> find(int fileId);

  /**
   * Reçu d'un fichier, relu après une copie non confirmée : attend la fin d'une transaction qui
   * l'écrit encore. À appeler hors de toute transaction.
   *
   * @param fileId ligne de la file
   * @return reçu, ou vide ; exception si l'attente expire ou si la lecture échoue
   */
  Optional<Receipt> findLocked(int fileId);

  /**
   * Insère le reçu, sans pièce jointe encore. Attend la fin d'une transaction concurrente sur la
   * même ligne.
   *
   * @param target cible
   * @param key clé de l'original
   * @param image image reconnue
   * @return faux si un reçu existe déjà
   */
  boolean insert(ImportTarget target, String key, boolean image);

  /**
   * Complète le reçu.
   *
   * @param fileId ligne de la file
   * @param attachmentId pièce jointe créée
   */
  void complete(int fileId, int attachmentId);

  /**
   * Reçu enregistré.
   *
   * @param target cible
   * @param file résultat
   */
  record Receipt(ImportTarget target, ImportedFile file) {}
}
