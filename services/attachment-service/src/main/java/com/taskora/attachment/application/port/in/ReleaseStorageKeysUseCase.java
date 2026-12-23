package com.taskora.attachment.application.port.in;

import java.util.List;

/** Libération des objets après une purge (T4, A-ATT-26, SC-ATTACH-062 et 063). Squelette. */
public interface ReleaseStorageKeysUseCase {
  /**
   * Supprime les objets, une seule fois par événement.
   *
   * @param eventId UUID en minuscules, déjà validé
   * @param keys clés reçues (1 à 5 000, doublons admis)
   * @return compteurs ({@code 0, 0} pour un événement déjà reçu)
   */
  ReleaseResult release(String eventId, List<String> keys);

  /**
   * Compteurs.
   *
   * @param released clés distinctes conformes au motif
   * @param skipped clés distinctes hors motif, jamais transmises au stockage
   */
  record ReleaseResult(int released, int skipped) {}
}
