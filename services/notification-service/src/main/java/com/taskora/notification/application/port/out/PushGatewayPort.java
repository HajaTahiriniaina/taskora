package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.time.Duration;

/** Envoi Web Push (N-ADR-3). Ne lève pas d'exception : une panne est un résultat. */
public interface PushGatewayPort {
  /**
   * Envoie une charge utile à un appareil.
   *
   * @param target appareil
   * @param payloadJson charge utile en clair
   * @param ttl durée de conservation demandée
   * @param urgency urgence
   * @return résultat
   */
  PushResult send(PushTarget target, byte[] payloadJson, Duration ttl, Urgency urgency);
}
