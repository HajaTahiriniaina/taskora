package com.taskora.attachment.domain.model;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Motif des clés de stockage ({@code Uploads::KEY_PATTERN}, A-ATT-4 point 1) : seule défense de
 * {@code /uploads} (E5). {@code \\d} = {@code [0-9]} (ASCII seul, sans {@code
 * UNICODE_CHARACTER_CLASS}).
 */
public final class KeyPattern {
  /**
   * Expression de Symfony, recopiée de {@code Uploads::KEY_PATTERN} (contrôlée par l'oracle O2).
   */
  public static final String REGEX =
      "\\d{4}/\\d{2}/[a-f0-9]{32}(?:\\.(?:png|jpg|gif|webp)|/[A-Za-z0-9][A-Za-z0-9._-]{0,119})";

  private static final Pattern KEY = Pattern.compile(REGEX);

  /**
   * {@code #^/uploads/(motif)$#} sans {@code D} : {@code $} accepte un {@code \n} final, et lui
   * seul ({@code UNIX_LINES}, comme PCRE).
   */
  private static final Pattern FROM_URL =
      Pattern.compile("^/uploads/(" + REGEX + ")$", Pattern.UNIX_LINES);

  private KeyPattern() {}

  /**
   * Correspondance totale ({@code \\A…\\z}), règle de la route {@code /uploads/{key}} (modificateur
   * {@code D} : un {@code \\n} final ne passe pas), sur la clé déjà décodée.
   *
   * @param key clé candidate
   * @return vrai si la clé satisfait le motif
   */
  public static boolean matches(String key) {
    return KEY.matcher(key).matches();
  }

  /**
   * Clé de {@code GET|HEAD /uploads/{clé}} : chemin <b>brut</b> après {@code /uploads/}, décodé des
   * {@code %xx} comme {@code rawurldecode} (un {@code %2F} devient {@code /}), puis correspondance
   * totale du motif (A-ATT-13 point 1).
   *
   * @param rawTail partie brute du chemin après {@code /uploads/}, non décodée
   * @return clé conforme, ou vide
   */
  public static Optional<String> fromRawPath(String rawTail) {
    return Optional.of(PhpUrlPath.rawUrlDecode(rawTail)).filter(KeyPattern::matches);
  }

  /**
   * {@code Uploads::keyFromUrl} : partie chemin de {@code parse_url}, puis {@code
   * #^/uploads/(motif)$#} sans {@code D}. Toute sortie satisfait {@link #matches(String)} (DV-1).
   *
   * @param url URL relative ou absolue
   * @return clé, ou vide
   */
  public static Optional<String> fromUrl(String url) {
    Matcher m = FROM_URL.matcher(PhpUrlPath.of(url));
    if (!m.find()) {
      return Optional.empty();
    }
    // DV-1 : la sécurité passe d'abord, une sortie hors motif strict n'est jamais rendue.
    return Optional.ofNullable(m.group(1)).filter(KeyPattern::matches);
  }
}
