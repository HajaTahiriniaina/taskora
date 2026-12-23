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

  /**
   * Indique si des réglages ont été lus au moins une fois (G-ADR-12).
   *
   * @return faux tant qu'aucune source lisible n'a été vue ; {@link #current()} ne doit alors pas
   *     servir
   */
  boolean loaded();
}
