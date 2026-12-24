package com.taskora.attachment.application.port.out;

import java.time.LocalDateTime;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Écritures sur {@code taskora.attachment} (A-ATT-19). Squelette de T2. */
public interface AttachmentWritePort {
  /**
   * Insère une ligne.
   *
   * @param cardId carte
   * @param uploaderId auteur, nul pour un membre Trello non rapproché
   * @param name nom (255 points de code au plus)
   * @param storageKey clé de l'original
   * @param mimeType type (120 caractères au plus)
   * @param size taille
   * @param thumbKey clé de la miniature ou nulle
   * @param createdAt heure murale de Paris
   * @return identifiant créé
   */
  int insert(
      int cardId,
      @Nullable Long uploaderId,
      String name,
      String storageKey,
      String mimeType,
      long size,
      @Nullable String thumbKey,
      LocalDateTime createdAt);

  /**
   * Renomme.
   *
   * @param id pièce jointe
   * @param name nouveau nom
   * @return nombre de lignes modifiées
   */
  int updateName(int id, String name);

  /**
   * Pose la clé d'aperçu si la ligne n'en a pas encore (ni nulle, ni {@code ''}, ni {@code '0'}).
   *
   * @param id pièce jointe
   * @param previewKey clé de l'aperçu
   * @return nombre de lignes modifiées (0 : ligne absente ou aperçu déjà posé)
   */
  int updatePreviewKeyIfAbsent(int id, String previewKey);

  /**
   * Supprime.
   *
   * @param id pièce jointe
   * @return nombre de lignes supprimées
   */
  int delete(int id);
}
