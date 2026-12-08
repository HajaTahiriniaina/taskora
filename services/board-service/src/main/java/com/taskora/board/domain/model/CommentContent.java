package com.taskora.board.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Champ {@code content} d'un commentaire ({@code ApiController::requireString} avec un maximum de
 * 100 000, E22) : non chaîne → 400 {@code Le champ "content" doit être une chaîne de caractères.} ;
 * {@code trim} de PHP (U+00A0 gardé) ; vide, absent ou {@code null} → 400 {@code Le champ "content"
 * est obligatoire.} ; puis {@code mb_substr(…, 0, 100000)} en points de code.
 */
public final class CommentContent {
  /** Longueur maximale en points de code ({@code CardController::comment}). */
  public static final int MAX_CODE_POINTS = 100_000;

  private CommentContent() {}

  /**
   * Valide et normalise la valeur reçue.
   *
   * @param raw valeur du corps analysé ({@code null} si absente ou JSON {@code null})
   * @return texte rogné et tronqué, jamais vide
   * @throws com.taskora.board.domain.exception.ValidationException message exact du contrat
   */
  public static String of(@Nullable Object raw) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
