package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.domain.routing.Family;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Une ligne d'accès par requête : {@code méthode chemin statut famille durée} (G-ADR-6 point 6). Ni
 * chaîne de requête, ni en-tête, ni corps.
 */
@Component
public final class AccessLogFilter implements WebFilter, Ordered {
  private static final Logger LOG = LoggerFactory.getLogger("com.taskora.gateway.access");

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    long start = System.nanoTime();
    exchange
        .getResponse()
        .beforeCommit(() -> {
          Object family = exchange.getAttribute(GatewayAttributes.FAMILY);
          var status = exchange.getResponse().getStatusCode();
          LOG.info(
              "{} {} {} {} {}ms",
              exchange.getRequest().getMethod(),
              GatewayAttributes.rawPath(exchange),
              status == null ? 200 : status.value(),
              family instanceof Family f ? f.name() : "-",
              (System.nanoTime() - start) / 1_000_000);
          return Mono.empty();
        });
    return chain.filter(exchange);
  }
}
