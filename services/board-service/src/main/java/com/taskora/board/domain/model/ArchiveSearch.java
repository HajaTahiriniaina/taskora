package com.taskora.board.domain.model;

import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recherche dans les cartes archivées ({@code CardRepository::archived} de Symfony) : {@code q}
 * trimé à la manière de PHP puis coupé à 100 points de code (P-T3-1), motif {@code LIKE} des titres
 * et descriptions et numéro visé quand {@code q} vaut {@code #N} ou {@code N}. Java pur.
 *
 * @param text mot-clé trimé et coupé, chaîne vide si absent
 */
public record ArchiveSearch(String text) {
  /** {@code ^#?(\d+)$} (chiffres ASCII seulement). */
  private static final Pattern NUMBER = Pattern.compile("#?([0-9]+)");

  /**
   * Recherche vide : aucune restriction.
   *
   * @return recherche vide
   */
  public static ArchiveSearch none() {
    return new ArchiveSearch("");
  }

  /**
   * Normalise le texte reçu.
   *
   * @param raw valeur brute du paramètre {@code q}
   * @return recherche
   */
  public static ArchiveSearch of(String raw) {
    return new ArchiveSearch(CardFilter.normalizeQ(raw));
  }

  /**
   * Vrai si un mot-clé restreint les cartes.
   *
   * @return faux pour une recherche vide
   */
  public boolean active() {
    return !text.isEmpty();
  }

  /**
   * Motif {@code LIKE} (liaison de paramètre), {@code %} et {@code _} échappés.
   *
   * @return motif
   */
  public String likePattern() {
    return CardFilter.likePattern(text);
  }

  /**
   * Numéro de carte visé ({@code (int) $m[1]}, saturé comme PHP).
   *
   * @return le numéro, vide si le texte n'a pas cette forme
   */
  public OptionalLong number() {
    Matcher m = NUMBER.matcher(text);
    return m.matches() ? OptionalLong.of(PhpValues.toInt(m.group(1))) : OptionalLong.empty();
  }
}
