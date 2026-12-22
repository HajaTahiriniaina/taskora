package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportValidationException;
import java.util.regex.Pattern;

/**
 * Clé et jeton Trello, en mémoire de requête seulement ; {@code toString()} sans valeur.
 *
 * @param key clé (32 hexadécimaux minuscules)
 * @param token jeton (32 à 256 alphanumériques)
 */
public record TrelloCredentials(String key, String token) {
  private static final String MALFORMED =
      "Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.";
  // « \n? » : le « $ » de PCRE accepte un saut de ligne final (parité PHP).
  private static final Pattern KEY_PATTERN = Pattern.compile("[a-f0-9]{32}\n?");
  private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9]{32,256}\n?");

  /**
   * {@code TrelloFileTransfer::assertCredentials}.
   *
   * @param key clé
   * @param token jeton
   * @throws com.taskora.imports.domain.model.ImportValidationException mal formé
   */
  public static void assertCredentials(String key, String token) {
    if (!KEY_PATTERN.matcher(key).matches() || !TOKEN_PATTERN.matcher(token).matches()) {
      throw new ImportValidationException(MALFORMED);
    }
  }

  @Override
  public String toString() {
    return "TrelloCredentials[masqués]";
  }
}
