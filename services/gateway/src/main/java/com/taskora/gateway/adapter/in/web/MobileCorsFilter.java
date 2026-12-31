package com.taskora.gateway.adapter.in.web;

import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.reactive.CorsUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * CORS de l'application mobile (G-ADR-17), avant tout filtre qui peut répondre. Les en-têtes sont
 * posés au départ de la réponse : ils remplacent ceux d'un service. Le pré-contrôle est répondu
 * ici.
 */
@Component
public final class MobileCorsFilter implements WebFilter, Ordered {
  private final CorsPolicy cors;

  MobileCorsFilter(CorsPolicy cors) {
    this.cors = cors;
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 1;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    ServerHttpRequest request = exchange.getRequest();
    String origin =
        cors.allowedOrigin(
            GatewayAttributes.rawPath(exchange),
            request.getHeaders().getOrEmpty(HttpHeaders.ORIGIN));
    if (origin == null) {
      return chain.filter(exchange);
    }
    ServerHttpResponse response = exchange.getResponse();
    response.beforeCommit(() -> {
      apply(response.getHeaders(), origin);
      return Mono.empty();
    });
    if (CorsUtils.isPreFlightRequest(request)) {
      response.setStatusCode(HttpStatus.NO_CONTENT);
      response
          .getHeaders()
          .set(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, CorsPolicy.ALLOWED_METHODS);
      response
          .getHeaders()
          .set(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, CorsPolicy.ALLOWED_HEADERS);
      return response.setComplete();
    }
    return chain.filter(exchange);
  }

  private static void apply(HttpHeaders headers, String origin) {
    headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
    headers.set(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, CorsPolicy.EXPOSED_HEADERS);
    headers.remove(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
    // « * » couvre déjà Origin ; les valeurs du service restent.
    if (headers.getVary().stream()
        .noneMatch(value -> "*".equals(value) || HttpHeaders.ORIGIN.equalsIgnoreCase(value))) {
      headers.add(HttpHeaders.VARY, HttpHeaders.ORIGIN);
    }
  }
}
