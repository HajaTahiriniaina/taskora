package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.push.PushTarget;
import java.util.List;
import java.util.Optional;

/** Appareils visés par la file (lot B). */
public interface PushTargetQueryPort {
  /**
   * Appareils du compte.
   *
   * @param userId compte
   * @return appareils, dans l'ordre des identifiants
   */
  List<PushTarget> targetsOf(long userId);

  /**
   * Relecture par {@code id} ET {@code user_id} (N-ADR-13 point 6).
   *
   * @param subscriptionId abonnement
   * @param userId compte
   * @return appareil, vide s'il a disparu ou changé de compte
   */
  Optional<PushTarget> target(long subscriptionId, long userId);
}
