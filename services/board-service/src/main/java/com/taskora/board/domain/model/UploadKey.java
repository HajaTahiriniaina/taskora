package com.taskora.board.domain.model;

import java.util.Optional;

/**
 * {@code Uploads::keyFromUrl} : chemin de l'URL ({@code parse_url(…, PHP_URL_PATH)}, tout hôte,
 * requête et fragment ignorés, caractères de contrôle remplacés par {@code _}) conforme à {@code
 * #^/uploads/(KEY_PATTERN)$#} ({@code $} de PCRE sans {@code D}).
 */
public final class UploadKey {
  /** {@code Uploads::KEY_PATTERN}. */
  public static final String KEY_PATTERN =
      "\\d{4}/\\d{2}/[a-f0-9]{32}(?:\\.(?:png|jpg|gif|webp)|/[A-Za-z0-9][A-Za-z0-9._-]{0,119})";

  private UploadKey() {}

  /**
   * Clé de stockage d'une URL.
   *
   * @param url URL brute
   * @return clé, ou vide si l'URL ne désigne pas un téléversement
   */
  public static Optional<String> fromUrl(String url) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
