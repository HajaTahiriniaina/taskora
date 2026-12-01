package com.taskora.board.domain.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Vecteurs du validateur FILTER_VALIDATE_EMAIL (revue fa493a2, A1 et m1).
 *
 * <p>Copie conforme de {@code com.taskora.identity.domain.model.EmailValidatorVectors} : identity
 * et board n'ont pas de module de test commun. Toute modification se reporte dans les deux
 * fichiers.
 *
 * <p>Les résultats attendus des vecteurs directs ont été obtenus avec filter_var de PHP 8.4.28
 * (PCRE 10.44), sauf les vecteurs de l'écart M1 (mots entre guillemets répétés, décision U18, ADR
 * A16 bis) : Symfony les refuse par la limite {@code pcre.backtrack_limit}, Java les accepte selon
 * la grammaire (divergence voulue).
 */
final class EmailValidatorVectors {
  /** Borne de filter_var, en octets UTF-8. */
  static final int MAX_BYTES = 320;

  /** Longueur maximale (en octets) des familles adversariales : au-delà de la borne. */
  static final int FAMILY_MAX_BYTES = 400;

  private EmailValidatorVectors() {}

  /** Vecteur direct : entrée, résultat de PHP, libellé. */
  record Direct(String label, String input, boolean valid) {
    @Override
    public String toString() {
      return label;
    }
  }

  /**
   * Famille adversariale : {@code prefix + unit × n + suffix}, pour n de 1 jusqu'à dépasser {@link
   * #FAMILY_MAX_BYTES}. Toutes les entrées sont invalides pour PHP (aucun domaine valide), quelle
   * que soit n.
   */
  record Family(String prefix, String unit, String suffix) {
    String of(int n) {
      return prefix + unit.repeat(n) + suffix;
    }

    /** Entrées de longueur croissante, de 1 répétition jusqu'à plus de 400 octets. */
    List<String> inputs() {
      int fixed = prefix.length() + suffix.length();
      int last = (FAMILY_MAX_BYTES - fixed) / unit.length() + 1;
      return IntStream.rangeClosed(1, last).mapToObj(this::of).toList();
    }

    @Override
    public String toString() {
      return "'" + prefix + "' + '" + unit + "' × n + '" + suffix + "'";
    }
  }

  /**
   * Familles à retour arrière : chaque guillemet, point ou tiret ambigu double le nombre de
   * découpages possibles pour une expression régulière naïve (revue fa493a2, §3.2).
   */
  static List<Family> families() {
    return List.of(
        new Family("", "a\"", "@"),
        new Family("", "a\"", ""),
        new Family("", "\"a", "@"),
        new Family("", "\\\"", "@"),
        new Family("", "\"\\a\"", "@"),
        new Family("", "a.", "@"),
        new Family("", "\\", "@"),
        new Family("", "\"", "@"),
        new Family("x@", "a.", "-"),
        new Family("x@", "a-", "!"),
        new Family("x@[IPv6:", "1:", "]"),
        new Family("\"\"@", "a.", "1"));
  }

  /** Partie locale entre guillemets de 64 échappements : 130 octets pour 64 unités comptées. */
  private static final String ESCAPED_LOCAL = "\"" + "\\a".repeat(64) + "\"";

  private static String boundAddress(int lastLabel) {
    return ESCAPED_LOCAL
        + "@"
        + "b".repeat(63)
        + "."
        + "c".repeat(63)
        + "."
        + "d".repeat(lastLabel);
  }

  /** Vecteurs directs vérifiés contre PHP 8.4.28. */
  static List<Direct> direct() {
    List<Direct> out = new ArrayList<>();
    // Bornes en octets : 319 et 320 valides, 321 refusé (253, 254 et 255 unités comptées).
    out.add(new Direct("319 octets", boundAddress(60), true));
    out.add(new Direct("320 octets", boundAddress(61), true));
    out.add(new Direct("321 octets", boundAddress(62), false));
    // Lookahead (?!C{255,}) : 254 unités valides, 255 refusées.
    String units = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + ".";
    out.add(new Direct("254 unités", units + "d".repeat(61), true));
    out.add(new Direct("255 unités", units + "d".repeat(62), false));
    // Lookahead (?!C{65,}@) : 64 unités avant « @ » valides, 65 refusées.
    out.add(new Direct("partie locale de 64", "a".repeat(64) + "@exemple.test", true));
    out.add(new Direct("partie locale de 65", "a".repeat(65) + "@exemple.test", false));
    out.add(
        new Direct(
            "partie locale de 65 échappements",
            "\"" + "\\a".repeat(65) + "\"@exemple.test",
            false));
    // Labels de 63 et 64 caractères.
    out.add(new Direct("label de 63", "a@" + "b".repeat(63) + ".test", true));
    out.add(new Direct("label de 64", "a@" + "b".repeat(64) + ".test", false));
    // Échappements dans une chaîne entre guillemets.
    out.add(new Direct("échappement de ~ (0x7E)", "\"\\~\"@exemple.test", true));
    out.add(new Direct("échappement de DEL (0x7F)", "\"\\\u007F\"@exemple.test", true));
    out.add(new Direct("échappement d'un octet ≥ 0x80", "\"\\é\"@exemple.test", false));
    out.add(new Direct("DEL entre guillemets", "\"\u007F\"@exemple.test", true));
    // Guillemets non fermés, mots vides.
    out.add(new Direct("guillemet non fermé", "\"abc@exemple.test", false));
    out.add(new Direct("guillemet final échappé", "\"abc\\\"@exemple.test", false));
    out.add(new Direct("barre oblique finale", "\"abc\\", false));
    out.add(new Direct("chaîne vide entre guillemets", "\"\"@exemple.test", true));
    out.add(new Direct("point final dans la partie locale", "a.@exemple.test", false));
    out.add(new Direct("point initial", ".a@exemple.test", false));
    out.add(new Direct("deux points consécutifs", "a..b@exemple.test", false));
    out.add(new Direct("mot vide en fin de chaîne", "a.", false));
    out.add(new Direct("partie locale absente", "@exemple.test", false));
    // Écart M1 accepté (décision U18, ADR A16 bis) : mots entre guillemets répétés,
    // ("a".)×k + "a"@exemple.test. Symfony les refuse (filter_var renvoie false dès k = 7, car
    // PCRE atteint pcre.backtrack_limit) ; identity et board les acceptent : attendu valide.
    out.add(new Direct("M1 : 8 mots entre guillemets", quotedWords(8) + "@exemple.test", true));
    out.add(new Direct("M1 : 16 mots entre guillemets", quotedWords(16) + "@exemple.test", true));
    out.add(new Direct("M1 : 32 mots entre guillemets", quotedWords(32) + "@exemple.test", true));
    return out;
  }

  /** Partie locale de l'écart M1 : {@code n} mots {@code "a"} séparés par des points. */
  private static String quotedWords(int n) {
    return String.join(".", Collections.nCopies(n, "\"a\""));
  }
}
