package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.push.PushTarget;
import java.util.Optional;

/**
 * Accès à {@code taskora.push_subscription} (N-ADR-2 point 2, N-ADR-12). Squelette de T2 :
 * BackCodeur complète (liste des appareils, écriture de l'abonnement, rapport d'envoi).
 */
public interface PushSubscriptionPort {

  /**
   * Abonnement de l'empreinte appartenant au compte.
   *
   * @param endpointHash SHA-256 de l'endpoint
   * @param userId compte courant
   * @return cible d'envoi, vide si inconnue ou d'un autre compte
   */
  Optional<PushTarget> findTarget(String endpointHash, long userId);
}
