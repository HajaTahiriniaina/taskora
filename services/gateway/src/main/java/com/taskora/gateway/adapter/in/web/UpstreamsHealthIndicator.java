package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Santé 503 ({@code OUT_OF_SERVICE}) tant que le fichier d'amonts n'a jamais été lu (G-ADR-12). */
@Component
public final class UpstreamsHealthIndicator implements HealthIndicator {
  private final ResolveUpstreamUseCase resolver;

  /**
   * Crée l'indicateur.
   *
   * @param resolver cas d'utilisation de résolution d'amont
   */
  public UpstreamsHealthIndicator(ResolveUpstreamUseCase resolver) {
    this.resolver = resolver;
  }

  @Override
  public Health health() {
    return resolver.ready() ? Health.up().build() : Health.outOfService().build();
  }
}
