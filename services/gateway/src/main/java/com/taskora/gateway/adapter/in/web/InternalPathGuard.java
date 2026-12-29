package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.ForbiddenRoutes;
import com.taskora.gateway.domain.routing.RouteTable;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Détermine la famille de la requête. {@code /internal/**} et {@code /api/internal/**} (comparés
 * sur le chemin décodé et normalisé) ne vont jamais vers un service : leur famille est {@link
 * Family#DEFAULT}, que {@link UnroutedPathFilter} termine par un 404 (G-ADR-6 point 5).
 */
@Component
public final class InternalPathGuard implements WebFilter, Ordered {

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 2;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String rawPath = GatewayAttributes.rawPath(exchange);
    if (GatewayAttributes.isApi(rawPath)) {
      Family family =
          ForbiddenRoutes.isInternal(rawPath)
              ? Family.DEFAULT
              : RouteTable.resolve(exchange.getRequest().getMethod().name(), rawPath);
      exchange.getAttributes().put(GatewayAttributes.FAMILY, family);
    }
    return chain.filter(exchange);
  }
}
