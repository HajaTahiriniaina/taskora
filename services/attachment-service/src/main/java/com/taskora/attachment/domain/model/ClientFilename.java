package com.taskora.attachment.domain.model;

/**
 * Nom envoyé par le client, réduit comme {@code php_ap_basename} (A-ATT-20 point 3) : sous-chaîne
 * après le dernier {@code /} ou {@code \}.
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
    return raw.substring(Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\')) + 1);
  }
}
