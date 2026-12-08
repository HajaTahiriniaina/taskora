package com.taskora.attachment.domain.model;

/**
 * Clé de stockage typée (A-ATT-2 point 1) : ne se construit que si {@link
 * KeyPattern#matches(String)} est vrai ; une clé hors motif ne peut donc jamais atteindre un
 * adaptateur de stockage.
 *
 * @param value clé conforme au motif
 */
public record StorageKey(String value) {
  /**
   * Garde du motif.
   *
   * @throws IllegalArgumentException clé hors motif (message sans la clé)
   */
  public StorageKey {
    if (!KeyPattern.matches(value)) {
      throw new IllegalArgumentException("Clé de stockage hors motif.");
    }
  }

  /**
   * Construit une clé.
   *
   * @param value clé candidate
   * @return clé typée
   * @throws IllegalArgumentException clé hors motif
   */
  public static StorageKey of(String value) {
    return new StorageKey(value);
  }
}
