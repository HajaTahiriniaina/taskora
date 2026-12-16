package com.taskora.notification.application.port.in;

/** {@code DELETE /api/push/devices/{id}} (N-ADR-12 point 1). */
public interface RemoveDeviceUseCase {

  /**
   * Retire un appareil du compte.
   *
   * @param userId compte courant
   * @param deviceId identifiant (forme canonique déjà contrôlée)
   * @return vrai si l'appareil existait et appartenait au compte
   */
  boolean removeDevice(long userId, int deviceId);
}
