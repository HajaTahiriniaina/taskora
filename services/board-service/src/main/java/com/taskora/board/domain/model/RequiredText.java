package com.taskora.board.domain.model;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;

/**
 * Texte obligatoire de Symfony ({@code ApiController::requireString}) : trim PHP, vide après trim →
 * 400, troncature en points de code ({@code mb_substr}).
 */
public final class RequiredText {
  private RequiredText() {}

  /**
   * Normalise un texte reçu.
   *
   * @param field nom du champ (pour le message d'erreur)
   * @param raw valeur brute (déjà contrôlée comme chaîne JSON)
   * @param max longueur maximale en points de code
   * @return texte trimé et tronqué
   * @throws com.taskora.board.domain.exception.ValidationException {@code Le champ "<nom>" est
   *     obligatoire.} si vide après trim
   */
  public static String of(String field, String raw, int max) {
    String trimmed = PhpString.trim(raw);
    if (trimmed.isEmpty()) {
      throw new ValidationException(DomainMessages.required(field));
    }
    return PhpString.truncate(trimmed, max);
  }
}
