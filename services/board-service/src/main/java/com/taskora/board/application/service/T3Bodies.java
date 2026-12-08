package com.taskora.board.application.service;

import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.PhpString;
import com.taskora.board.domain.model.RequiredText;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Lectures de champs communes aux corps de la tranche T3 (E22, {@code isset} de PHP). */
final class T3Bodies {
  /** Longueur maximale d'une couleur d'étiquette (colonne {@code label.color}). */
  static final int COLOR_MAX = 20;

  private T3Bodies() {}

  /**
   * Champ texte pris seulement s'il est présent et non {@code null} ({@code isset}) ; chaîne exigée
   * sinon (E22).
   *
   * @param body corps
   * @param name nom du champ
   * @return valeur, ou vide si absent ou {@code null}
   */
  static Optional<String> presentString(ParsedBody body, String name) {
    @Nullable Object raw = body.raw(name);
    if (raw == null) {
      return Optional.empty();
    }
    if (raw instanceof String s) {
      return Optional.of(s);
    }
    throw new ValidationException(DomainMessages.notString(name));
  }

  /**
   * Texte obligatoire de {@code requireString} : absent, {@code null} ou vide après trim → 400
   * obligatoire ; non chaîne → 400 E22 ; tronqué en points de code.
   *
   * @param body corps
   * @param name nom du champ
   * @param max longueur maximale
   * @return texte normalisé
   */
  static String required(ParsedBody body, String name, int max) {
    return RequiredText.of(name, presentString(body, name).orElse(""), max);
  }

  /**
   * Couleur d'étiquette ({@code color}) : prise si présente et non {@code null} ; chaîne exigée
   * (E22), 20 points de code au plus ({@code Couleur invalide.}), sans trim.
   *
   * @param body corps
   * @return couleur, ou vide si absente ou {@code null}
   */
  static Optional<String> color(ParsedBody body) {
    Optional<String> color = presentString(body, "color");
    if (color.isPresent() && PhpString.length(color.get()) > COLOR_MAX) {
      throw new ValidationException(DomainMessages.INVALID_COLOR);
    }
    return color;
  }
}
