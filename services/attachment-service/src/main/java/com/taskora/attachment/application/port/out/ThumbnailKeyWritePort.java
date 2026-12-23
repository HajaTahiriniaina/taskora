package com.taskora.attachment.application.port.out;

/** Mise à jour conditionnelle de {@code thumb_key} (T4, DV-28). Squelette. */
public interface ThumbnailKeyWritePort {
  /**
   * Pose la clé seulement si la colonne est encore vide ({@code NULL}, {@code ''} ou {@code '0'}).
   *
   * @param attachmentId pièce jointe
   * @param thumbKey clé de la miniature écrite
   * @return nombre de lignes modifiées
   */
  int updateThumbKeyIfAbsent(int attachmentId, String thumbKey);
}
