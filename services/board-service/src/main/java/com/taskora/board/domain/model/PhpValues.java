package com.taskora.board.domain.model;

import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Conversions de PHP reproduites par des fonctions pures (B-ADR-14 point 2) : {@code (int)} /
 * {@code intval}, {@code (array)}, valeurs « falsy ». Les valeurs d'entrée sont celles d'un JSON
 * décodé : {@code null}, {@link Boolean}, {@link Number} (entiers et flottants), {@link String},
 * {@link List} (tableau JSON), {@link java.util.Map} (objet JSON, que {@code json_decode(…, true)}
 * rend comme un tableau associatif).
 *
 * <p>Squelette (BackTesteur) : corps à écrire par BackCodeur.
 */
public final class PhpValues {
  private PhpValues() {}

  /**
   * {@code (int) $value} sur 64 bits : {@code null} → 0, booléen → 0 ou 1, flottant tronqué vers
   * zéro, chaîne numérique lue en tête (espaces initiaux permis, exposant permis, sinon 0), tableau
   * vide → 0 et tableau non vide → 1.
   *
   * @param value valeur décodée
   * @return entier de PHP
   */
  public static long toInt(@Nullable Object value) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code (array) $value}, vu comme la suite des valeurs itérées par {@code foreach} : {@code
   * null} → vide, scalaire → une valeur, tableau JSON → ses éléments, objet JSON → ses valeurs dans
   * l'ordre.
   *
   * @param value valeur décodée
   * @return valeurs du tableau
   */
  public static List<@Nullable Object> toArray(@Nullable Object value) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Valeur « falsy » de PHP : {@code null}, {@code false}, {@code 0}, {@code 0.0} (et {@code
   * -0.0}), {@code ""}, {@code "0"}, tableau vide (un objet JSON vide aussi : PHP le décode en
   * {@code []}).
   *
   * @param value valeur décodée
   * @return vrai si PHP la juge fausse
   */
  public static boolean isFalsy(@Nullable Object value) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
