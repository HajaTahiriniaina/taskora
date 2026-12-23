package com.taskora.gateway.adapter.in.web;

import java.util.List;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Supprime en entrée, avant tout autre filtre et sur toutes les routes, {@code X-User-Id}, {@code
 * X-Forwarded-User}, {@code X-Internal-Secret} et tout en-tête préfixé {@code X-Internal-} (G-ADR-6
 * point 4, insensible à la casse). N'injecte aucun en-tête d'identité (DP-GW-2).
 */
@Component
public final class StripIdentityHeadersFilter implements WebFilter, Ordered {
  private static final List<String> FORBIDDEN =
      List.of("x-user-id", "x-forwarded-user", "x-internal-secret");
  private static final String INTERNAL_PREFIX = "x-internal-";

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 1;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    List<String> names =
        exchange.getRequest().getHeaders().headerNames().stream()
            .filter(StripIdentityHeadersFilter::isForbidden)
            .toList();
    if (names.isEmpty()) {
      return chain.filter(exchange);
    }
    return chain.filter(
        exchange
            .mutate()
            .request(request -> request.headers(headers -> names.forEach(headers::remove)))
            .build());
  }

  private static boolean isForbidden(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    return FORBIDDEN.contains(lower) || lower.startsWith(INTERNAL_PREFIX);
  }
}
