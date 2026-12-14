package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.StorageKey;
import java.util.Optional;

/**
 * Requête unique du nom de téléchargement (A-ATT-13 point 2) : {@code storage_key = :k OR
 * preview_key = :k OR thumb_key = :k LIMIT 1}, sans cache. Squelette de T1.
 */
public interface DownloadNameQueryPort {
  /**
   * Ligne portant la clé (collation insensible à la casse).
   *
   * @param key clé demandée
   * @return ligne (seuls {@code name}, {@code storageKey}, {@code previewKey} et {@code thumbKey}
   *     sont significatifs), ou vide
   */
  Optional<AttachmentRow> findForDelivery(StorageKey key);
}
