package com.taskora.gateway.support;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Note la cible {@code hôte:port} de chaque requête que la gateway s'apprête à relayer. Les cibles
 * en boucle locale (WireMock) sont relayées normalement ; les autres (noms de services de la pile)
 * ne sont jamais appelées : la réponse est 200 avec la cible en corps. Aucun test ne dépend ainsi
 * de la résolution DNS de la machine.
 *
 * <p>Classe sans annotation de composant : elle n'entre que dans les contextes qui l'importent.
 */
public final class TargetRecorder implements GlobalFilter, Ordered {
  private final List<String> targets = new CopyOnWriteArrayList<>();

  /** Après le calcul de l'URL d'amont (10001), avant le relais Netty. */
  @Override
  public int getOrder() {
    return 10_002;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    URI target = exchange.getRequiredAttribute(ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR);
    String authority = target.getRawAuthority();
    targets.add(authority);
    if ("127.0.0.1".equals(target.getHost())) {
      return chain.filter(exchange);
    }
    byte[] body = authority.getBytes(StandardCharsets.UTF_8);
    var response = exchange.getResponse();
    response.setStatusCode(HttpStatus.OK);
    response.getHeaders().set("Content-Type", "text/plain");
    response.getHeaders().setContentLength(body.length);
    return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
  }

  public List<String> targets() {
    return List.copyOf(targets);
  }

  public void clear() {
    targets.clear();
  }
}
