package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Tant que le fichier d'amonts n'a jamais été lu, tout {@code /api/} répond 503 sans appel, avant
 * même le contrôle du jeton (G-ADR-12) : appeler les services par défaut annulerait en silence les
 * réglages du fichier. Cela vaut aussi pour la santé publique et les routes sans service.
 */
@Component
public final class UpstreamReadinessFilter implements WebFilter, Ordered {
  private final ResolveUpstreamUseCase resolver;

  /**
   * Crée le filtre.
   *
   * @param resolver cas d'utilisation de résolution d'amont
   */
  public UpstreamReadinessFilter(ResolveUpstreamUseCase resolver) {
    this.resolver = resolver;
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 3;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    if (GatewayAttributes.isApi(GatewayAttributes.rawPath(exchange)) && !resolver.ready()) {
      return Mono.error(new UpstreamUnavailableException());
    }
    return chain.filter(exchange);
  }
}
