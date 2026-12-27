package com.taskora.gateway.adapter.in.web;

import com.taskora.gateway.domain.routing.PublicRoutes;
import com.taskora.security.jwt.JwtValidation;
import com.taskora.security.jwt.LexikError;
import com.taskora.security.jwt.LexikErrorResponse;
import com.taskora.security.jwt.LexikJwtValidator;
import com.taskora.security.jwt.LexikTokenExtractor;
import java.util.Optional;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Valide le jeton Lexik de toute requête sous {@code /api/} hors routes publiques ; un refus répond
 * par {@link LexikErrorResponse}, sans appel à l'amont. Seul l'en-tête {@code Authorization} est lu
 * (jamais le corps, la requête ni les cookies).
 */
@Component
public final class LexikJwtGatewayFilter implements WebFilter, Ordered {
  private final LexikTokenExtractor extractor = new LexikTokenExtractor();
  private final LexikJwtValidator validator;

  /**
   * Crée le filtre.
   *
   * @param validator validateur de jetons
   */
  public LexikJwtGatewayFilter(LexikJwtValidator validator) {
    this.validator = validator;
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 4;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    String rawPath = GatewayAttributes.rawPath(exchange);
    if (!GatewayAttributes.isApi(rawPath) || PublicRoutes.isPublic(rawPath)) {
      return chain.filter(exchange);
    }
    Optional<String> token =
        extractor.extract(exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
    if (token.isEmpty()) {
      return reject(exchange, LexikError.NOT_FOUND);
    }
    return switch (validator.validate(token.get())) {
      case JwtValidation.Valid valid -> chain.filter(exchange);
      case JwtValidation.Rejected rejected -> reject(exchange, rejected.error());
    };
  }

  private static Mono<Void> reject(ServerWebExchange exchange, LexikError error) {
    LexikErrorResponse error401 = LexikErrorResponse.of(error);
    ServerHttpResponse response = exchange.getResponse();
    response.setStatusCode(HttpStatusCode.valueOf(error401.status()));
    error401.headers().forEach((name, value) -> response.getHeaders().set(name, value));
    // Posé par Spring Security sur les services : la gateway, qui répond à leur place, le pose
    // aussi.
    response.getHeaders().set("X-Content-Type-Options", "nosniff");
    byte[] body = error401.body();
    response.getHeaders().setContentLength(body.length);
    DataBuffer buffer = response.bufferFactory().wrap(body);
    return response.writeWith(Mono.just(buffer));
  }
}
