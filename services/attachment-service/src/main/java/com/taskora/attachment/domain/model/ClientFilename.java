package com.taskora.attachment.domain.model;

/**
 * Nom envoyé par le client, réduit comme {@code php_ap_basename} (A-ATT-20 point 3) : sous-chaîne
 * après le dernier {@code /} ou {@code \}. Squelette de T2.
 */
public final class ClientFilename {
  private ClientFilename() {}

  /**
   * Réduit le nom brut du champ {@code filename} d'un envoi multipart.
   *
   * @param raw nom brut
   * @return nom sans dossier
   */
  public static String of(String raw) {
    throw new UnsupportedOperationException("T2 : ClientFilename.of");
  }
}
