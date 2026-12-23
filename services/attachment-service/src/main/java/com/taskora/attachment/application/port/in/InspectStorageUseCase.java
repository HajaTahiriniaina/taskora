package com.taskora.attachment.application.port.in;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Inspection des objets du stockage pour board (T4, A-ATT-26, SC-ATTACH-061). Squelette. */
public interface InspectStorageUseCase {
  /**
   * Type et taille des objets demandés, en lecture seule.
   *
   * @param keys clés demandées (1 à 50, distinctes), telles que reçues
   * @return une entrée par clé, dans l'ordre ; vide si l'objet est absent ou la clé hors motif
   */
  Map<String, Optional<InspectedObject>> inspect(List<String> keys);

  /**
   * Objet présent.
   *
   * @param type type du stockage
   * @param size taille en octets
   */
  record InspectedObject(String type, long size) {}
}
