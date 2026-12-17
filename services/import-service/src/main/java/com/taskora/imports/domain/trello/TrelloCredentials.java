package com.taskora.imports.domain.trello;

/**
 * Clé et jeton Trello, en mémoire de requête seulement ; {@code toString()} sans valeur.
 *
 * @param key clé (32 hexadécimaux minuscules)
 * @param token jeton (32 à 256 alphanumériques)
 */
public record TrelloCredentials(String key, String token) {

  /**
   * {@code TrelloFileTransfer::assertCredentials}.
   *
   * @param key clé
   * @param token jeton
   * @throws com.taskora.imports.domain.model.ImportValidationException mal formé
   */
  public static void assertCredentials(String key, String token) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
