package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase;
import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase.ResolvedUpstream;
import com.taskora.gateway.domain.routing.Family;
import java.net.InetSocketAddress;
import java.net.URI;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Calcule l'URL d'amont de chaque requête (G-ADR-3) : {@code http://host:port} de la famille,
 * chemin et chaîne de requête transmis sous forme brute (G-ADR-5). Ajoute {@code X-Real-IP} et
 * {@code X-Forwarded-Proto} s'ils manquent ; ceux de nginx sont conservés tels quels.
 */
@Component
public final class UpstreamRoutingFilter implements GlobalFilter, Ordered {
  private final ResolveUpstreamUseCase resolver;

  /**
   * Crée le filtre.
   *
   * @param resolver cas d'utilisation de résolution d'amont
   */
  public UpstreamRoutingFilter(ResolveUpstreamUseCase resolver) {
    this.resolver = resolver;
  }

  /** Après {@code RouteToRequestUrlFilter} (10000), avant le relais Netty. */
  @Override
  public int getOrder() {
    return 10_001;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Object attribute = exchange.getAttribute(GatewayAttributes.FAMILY);
    Family family = attribute instanceof Family f ? f : Family.DEFAULT;
    ResolvedUpstream upstream = resolver.resolve(family);
    String hostPort = upstream.hostPort();
    if (hostPort == null) {
      return Mono.error(new UpstreamUnavailableException());
    }
    URI original = exchange.getRequest().getURI();
    String rawQuery = original.getRawQuery();
    URI target =
        URI.create(
            "http://"
                + hostPort
                + original.getRawPath()
                + (rawQuery == null ? "" : "?" + rawQuery));
    exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR, target);
    return chain.filter(withForwardedProto(withRealIp(exchange)));
  }

  private static ServerWebExchange withForwardedProto(ServerWebExchange exchange) {
    String scheme = exchange.getRequest().getURI().getScheme();
    if (scheme == null || exchange.getRequest().getHeaders().containsHeader("X-Forwarded-Proto")) {
      return exchange;
    }
    return exchange
        .mutate()
        .request(request -> request.header("X-Forwarded-Proto", scheme))
        .build();
  }

  private static ServerWebExchange withRealIp(ServerWebExchange exchange) {
    InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
    if (remote == null
        || remote.getAddress() == null
        || exchange.getRequest().getHeaders().containsHeader("X-Real-IP")) {
      return exchange;
    }
    String address = remote.getAddress().getHostAddress();
    return exchange.mutate().request(request -> request.header("X-Real-IP", address)).build();
  }
}
