package com.taskora.attachment.domain.model;

import java.util.Optional;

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

  private KeyPattern() {}

  /**
   * Correspondance totale ({@code \\A…\\z}), règle de la route {@code /uploads/{key}} (modificateur
   * {@code D} : un {@code \\n} final ne passe pas), sur la clé déjà décodée.
   *
   * @param key clé candidate
   * @return vrai si la clé satisfait le motif
   */
  public static boolean matches(String key) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code Uploads::keyFromUrl} : partie chemin de {@code parse_url}, puis {@code
   * #^/uploads/(motif)$#} sans {@code D}. Toute sortie satisfait {@link #matches(String)} (DV-1).
   *
   * @param url URL relative ou absolue
   * @return clé, ou vide
   */
  public static Optional<String> fromUrl(String url) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
