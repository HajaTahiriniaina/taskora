package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.PublicRoutes;
import java.nio.charset.StandardCharsets;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Termine toute requête sous {@code /api/} sans service (famille {@link Family#DEFAULT}), sans
 * appel à un amont : santé publique pour {@code GET} et {@code HEAD /api/health}, 404 sinon. Passe
 * après la disponibilité des amonts (503) et le contrôle du jeton (401). Rien de la requête n'est
 * repris dans la réponse.
 */
@Component
public final class UnroutedPathFilter implements WebFilter, Ordered {
  private static final byte[] HEALTH =
      "{\"status\":\"ok\",\"app\":\"Taskora\"}".getBytes(StandardCharsets.UTF_8);
  private static final byte[] NOT_FOUND =
      "{\"error\":\"Ressource introuvable.\"}".getBytes(StandardCharsets.UTF_8);

  /** Après la limite de connexion, qui ne concerne qu'une route servie. */
  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 7;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String rawPath = GatewayAttributes.rawPath(exchange);
    if (!GatewayAttributes.isApi(rawPath)
        || exchange.getAttribute(GatewayAttributes.FAMILY) != Family.DEFAULT) {
      return chain.filter(exchange);
    }
    HttpMethod method = exchange.getRequest().getMethod();
    boolean health =
        PublicRoutes.isHealth(rawPath)
            && (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method));
    ServerHttpResponse response = exchange.getResponse();
    response.setStatusCode(health ? HttpStatus.OK : HttpStatus.NOT_FOUND);
    HttpHeaders headers = response.getHeaders();
    headers.set(HttpHeaders.CONTENT_TYPE, "application/json");
    headers.set(HttpHeaders.CACHE_CONTROL, "no-cache, private");
    headers.set("X-Content-Type-Options", "nosniff");
    // HEAD : le serveur garde Content-Length et n'envoie pas le corps.
    return ResponseBodies.write(response, health ? HEALTH : NOT_FOUND);
  }
}
