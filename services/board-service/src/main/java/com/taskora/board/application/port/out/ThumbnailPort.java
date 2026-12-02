package com.taskora.board.application.port.out;

import java.util.Optional;

/**
 * Miniature d'une pièce jointe, générée par Symfony ({@code POST
 * /internal/attachments/{id}/thumbnail}, SC-CARD-037). Appel synchrone, <b>avant</b> l'ouverture de
 * la transaction (B-ADR-4 point 5), délais courts ; tout échec donne {@link Optional#empty()} et
 * l'original sert de couverture.
 */
public interface ThumbnailPort {

  /**
   * Garantit la miniature d'une image.
   *
   * @param attachmentId pièce jointe
   * @return clé de la miniature, ou vide (non image, échec de génération, Symfony injoignable ou
   *     réponse illisible)
   */
  Optional<String> ensureThumbnail(int attachmentId);
}
