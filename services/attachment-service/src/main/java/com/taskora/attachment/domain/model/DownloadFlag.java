package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Paramètre {@code download} de {@code /uploads/{clé}} : {@code InputBag::getBoolean('download')}
 * lu sur la chaîne de requête brute avec les règles de {@code parse_str} et de {@code
 * FILTER_VALIDATE_BOOL} (A-ATT-13 point 3, oracle O15). Squelette de T1 : BackCodeur implémente.
 */
public enum DownloadFlag {
  /** Téléchargement forcé ({@code 1}, {@code true}, {@code on}, {@code yes}). */
  TRUE,
  /** Affichage permis (absent, vide, {@code 0}, {@code false}, {@code off}, {@code no}). */
  FALSE,
  /** Valeur refusée ou tableau : 400. */
  INVALID;

  /**
   * Analyse la chaîne de requête brute.
   *
   * @param rawQuery chaîne de requête sans le {@code ?}, ou nul
   * @return décision
   */
  public static DownloadFlag parse(@Nullable String rawQuery) {
    throw new UnsupportedOperationException("T1 : DownloadFlag.parse");
  }
}
