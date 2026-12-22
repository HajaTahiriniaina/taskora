package com.taskora.imports.application.port.in;

import com.taskora.imports.domain.client.TrelloAccount;

/** Vérification d'une clé et d'un jeton Trello (IF16). */
public interface CheckTrelloCredentialsUseCase {
  /**
   * Vérifie les identifiants ({@code trim} déjà appliqué par l'appelant).
   *
   * @param key clé
   * @param token jeton
   * @return compte Trello
   * @throws com.taskora.imports.domain.model.ImportValidationException mal formés (400)
   * @throws com.taskora.imports.domain.client.TrelloCheckException refus ou panne (422, 502)
   */
  TrelloAccount check(String key, String token);
}
