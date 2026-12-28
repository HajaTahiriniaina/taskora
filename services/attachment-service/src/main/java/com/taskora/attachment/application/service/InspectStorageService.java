package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.InspectStorageUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.StorageKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Inspection (T4) : lecture seule, clés interrogées l'une après l'autre. L'échéance est vérifiée
 * entre deux clés seulement : un appel au stockage isolé n'est pas interrompu. Un dépassement
 * constaté entre deux clés fait échouer toute la requête (DV-31) ; pendant la dernière clé, il est
 * sans effet.
 */
public final class InspectStorageService implements InspectStorageUseCase {
  private final ObjectStoragePort storage;
  private final Clock clock;
  private final Duration deadline;

  /**
   * Crée le service.
   *
   * @param storage stockage
   * @param clock horloge de l'échéance
   * @param deadline échéance globale, vérifiée entre deux clés (2,5 s, DV-31)
   */
  public InspectStorageService(ObjectStoragePort storage, Clock clock, Duration deadline) {
    this.storage = storage;
    this.clock = clock;
    this.deadline = deadline;
  }

  @Override
  public Map<String, Optional<InspectedObject>> inspect(List<String> keys) {
    Instant limit = clock.instant().plus(deadline);
    Map<String, Optional<InspectedObject>> objects = new LinkedHashMap<>();
    for (String key : keys) {
      if (clock.instant().isAfter(limit)) {
        throw new StorageUnavailableException("inspect", keys.size(), "Deadline", null);
      }
      objects.put(key, KeyPattern.matches(key) ? find(StorageKey.of(key)) : Optional.empty());
    }
    return objects;
  }

  private Optional<InspectedObject> find(StorageKey key) {
    return storage.info(key).map(info -> new InspectedObject(info.type(), info.size()));
  }
}
