package com.taskora.gateway.domain.routing;

/**
 * Familles de routes : une par service (G-ADR-4). {@link #DEFAULT} regroupe les routes sans service
 * : aucune adresse, la gateway répond elle-même.
 */
public enum Family {
  IDENTITY,
  BOARD,
  ATTACHMENT,
  NOTIFICATION,
  IMPORT,
  DEFAULT
}
