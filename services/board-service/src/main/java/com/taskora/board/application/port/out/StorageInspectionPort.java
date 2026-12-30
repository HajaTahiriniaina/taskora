package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.StoredObject;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Inspection synchrone des objets du stockage ({@code POST /internal/storage/inspect}
 * d'attachment-service, B-ADR-6), appelée <b>hors</b> transaction ; attachment-service la reprendra
 * en phase 4.
 */
public interface StorageInspectionPort {

  /**
   * Existence, type et taille de chaque clé.
   *
   * @param keys 1 à 50 clés distinctes
   * @return une entrée par clé demandée : objet, ou vide s'il est absent
   * @throws StorageInspectionFailedException inspection impossible
   */
  Map<String, Optional<StoredObject>> inspect(List<String> keys);
}
