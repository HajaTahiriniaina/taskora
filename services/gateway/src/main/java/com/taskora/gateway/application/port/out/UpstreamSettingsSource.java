package com.taskora.gateway.application.port.out;

import com.taskora.gateway.domain.routing.UpstreamSettings;

/** Source des amonts, relue à chaud par son adapter. */
public interface UpstreamSettingsSource {

  /**
   * Réglages en vigueur.
   *
   * @return les dernières valeurs valides
   */
  UpstreamSettings current();
}
