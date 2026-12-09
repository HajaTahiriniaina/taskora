package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Nom de téléchargement de {@code /uploads/{key}} ({@code AttachmentRepository::downloadName}, puis
 * {@code basename($key)} sans ligne), comparaisons strictes de PHP (C-AF17).
 */
public final class DownloadName {
  private DownloadName() {}

  /**
   * Calcule le nom.
   *
   * @param row ligne trouvée par la requête (collation insensible à la casse), ou nul
   * @param key clé demandée
   * @return nom de téléchargement
   */
  public static String of(@Nullable AttachmentRow row, String key) {
    if (row == null) {
      return PhpPathinfo.basename(key);
    }
    // match ($key) { storageKey => nom, previewKey => .pdf, default => .webp } (===)
    if (key.equals(row.storageKey())) {
      return row.name();
    }
    String stem = PhpPathinfo.filename(row.name());
    return key.equals(row.previewKey()) ? stem + ".pdf" : stem + ".webp";
  }
}
