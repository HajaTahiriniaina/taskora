package com.taskora.attachment.domain.model;

import java.time.YearMonth;
import java.util.Locale;

/** Fabrication de la clé {@code AAAA/MM/<32 hex>/apercu.pdf} (A-ATT-23). */
public final class PreviewKeyFactory {
  private PreviewKeyFactory() {}

  /**
   * Clé d'un nouvel aperçu.
   *
   * @param hex 32 caractères hexadécimaux minuscules
   * @param month mois de Paris à la conversion
   * @return clé conforme à {@link KeyPattern}
   */
  public static StorageKey create(String hex, YearMonth month) {
    return StorageKey.of(
        String.format(
            Locale.ROOT, "%04d/%02d/%s/apercu.pdf", month.getYear(), month.getMonthValue(), hex));
  }
}
