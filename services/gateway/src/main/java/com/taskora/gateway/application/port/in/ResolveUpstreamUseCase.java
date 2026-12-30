package com.taskora.gateway.application.port.in;

import com.taskora.gateway.domain.routing.Family;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Cas d'utilisation : de la famille d'une requête à l'amont qui la sert. */
public interface ResolveUpstreamUseCase {

  /**
   * Amont d'une famille.
   *
   * @param family famille de la requête
   * @return l'amont, dont l'adresse est nulle si la famille n'a pas d'amont ou s'il n'est pas
   *     utilisable (port hors 1 à 65535)
   */
  ResolvedUpstream resolve(Family family);

  /**
   * Indique si la gateway connaît ses amonts (G-ADR-12).
   *
   * @return faux tant que les réglages n'ont jamais été lus : aucun amont ne doit être appelé
   */
  boolean ready();

  /**
   * Amont résolu.
   *
   * @param family famille
   * @param hostPort {@code host:port}, ou null si aucun amont n'est utilisable
   */
  record ResolvedUpstream(Family family, @Nullable String hostPort) {}
}
