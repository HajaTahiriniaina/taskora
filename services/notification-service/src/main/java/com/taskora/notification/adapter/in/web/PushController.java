package com.taskora.notification.adapter.in.web;

import com.taskora.notification.application.port.in.GetPushConfigQuery;
import com.taskora.notification.application.port.in.RemoveDeviceUseCase;
import com.taskora.notification.application.port.in.SendTestPushUseCase;
import com.taskora.notification.application.port.in.SubscribeUseCase;
import com.taskora.notification.application.port.in.UnsubscribeUseCase;

/**
 * Les cinq routes de T2 ({@code ^/api/push(/.*)?$}). Squelette : BackCodeur ajoute les annotations
 * de contrôleur, les routes et leurs réponses.
 */
public class PushController {

  /**
   * Crée le contrôleur.
   *
   * @param config configuration et appareils
   * @param subscribe abonnement
   * @param unsubscribe désabonnement
   * @param remove retrait d'un appareil
   * @param test notification de test
   */
  public PushController(
      GetPushConfigQuery config,
      SubscribeUseCase subscribe,
      UnsubscribeUseCase unsubscribe,
      RemoveDeviceUseCase remove,
      SendTestPushUseCase test) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
