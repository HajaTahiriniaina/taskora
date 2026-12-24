package com.taskora.imports.domain.file;

/** Résultat typé de l'envoi d'un fichier à attachment-service. */
public sealed interface AttachmentResult {
  /**
   * Pièce jointe créée, ou déjà créée par un envoi précédent.
   *
   * @param attachmentId identifiant
   */
  record Copied(long attachmentId) implements AttachmentResult {}

  /** Refus définitif ou réponse inattendue. */
  record Rejected() implements AttachmentResult {}

  /** 503, connexion refusée, coupure, délai : à reprendre plus tard. */
  record Unavailable() implements AttachmentResult {}

  /** 401 : secret refusé, erreur de configuration. */
  record SecretRefused() implements AttachmentResult {}
}
