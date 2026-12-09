package com.taskora.attachment.application.port.in;

import com.taskora.attachment.domain.model.StorageKey;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Diffusion de {@code GET|HEAD /uploads/{clé}} (A-ATT-13 point 4). Squelette de T1. */
public interface DeliverUploadUseCase {
  /**
   * Décide de la diffusion.
   *
   * @param key clé déjà validée par {@code KeyPattern} (garde portée par le type)
   * @param rawQuery chaîne de requête brute, ou nulle
   * @return résultat scellé
   */
  UploadDelivery deliver(StorageKey key, @Nullable String rawQuery);
}
