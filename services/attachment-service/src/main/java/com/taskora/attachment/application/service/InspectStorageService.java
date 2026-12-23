package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.InspectStorageUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Inspection (T4). Squelette sans comportement. */
public final class InspectStorageService implements InspectStorageUseCase {
  /**
   * Crée le service.
   *
   * @param storage stockage
   * @param clock horloge de l'échéance
   * @param deadline échéance globale, vérifiée avant chaque clé (2,5 s, DV-31)
   */
  public InspectStorageService(ObjectStoragePort storage, Clock clock, Duration deadline) {}

  @Override
  public Map<String, Optional<InspectedObject>> inspect(List<String> keys) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
