package com.taskora.gateway.adapter.in.web;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

/**
 * Erreurs émises par la gateway (G-ADR-7) : connexion refusée ou nom inconnu → 502, délai dépassé →
 * 504, aucun amont utilisable → 503, corps {@code {"error":"Erreur interne du serveur."}} sans nom
 * d'hôte ni trace. Hors {@code /api/} : 404 au corps vide. Seul le nom de la classe de l'exception
 * est journalisé.
 */
@Component
public final class UpstreamErrorHandler implements WebExceptionHandler, Ordered {
  private static final Logger LOG = LoggerFactory.getLogger(UpstreamErrorHandler.class);
  private static final byte[] BODY =
      "{\"error\":\"Erreur interne du serveur.\"}".getBytes(StandardCharsets.UTF_8);

  /** Avant le gestionnaire d'erreurs par défaut de Spring Boot (ordre -1). */
  @Override
  public int getOrder() {
    return -2;
  }

  @Override
  public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
    ServerHttpResponse response = exchange.getResponse();
    if (response.isCommitted()) {
      return Mono.error(error);
    }
    if (error instanceof ResponseStatusException status
        && status.getStatusCode().is4xxClientError()) {
      response.setStatusCode(status.getStatusCode());
      return response.setComplete();
    }
    HttpStatusCode status = statusOf(error);
    LOG.warn("Erreur amont {} : {}", status.value(), rootCauseName(error));
    response.setStatusCode(status);
    response.getHeaders().set("Content-Type", "application/json");
    response.getHeaders().setContentLength(BODY.length);
    DataBuffer buffer = response.bufferFactory().wrap(BODY);
    return response.writeWith(Mono.just(buffer));
  }

  private static HttpStatusCode statusOf(Throwable error) {
    if (error instanceof UpstreamUnavailableException) {
      return HttpStatus.SERVICE_UNAVAILABLE;
    }
    if (error instanceof ResponseStatusException status
        && status.getStatusCode().value() == HttpStatus.GATEWAY_TIMEOUT.value()) {
      return HttpStatus.GATEWAY_TIMEOUT;
    }
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof TimeoutException
          || cause.getClass().getSimpleName().contains("Timeout")
              && !cause.getClass().getSimpleName().contains("Connect")) {
        return HttpStatus.GATEWAY_TIMEOUT;
      }
      if (cause instanceof ConnectException || cause instanceof UnknownHostException) {
        return HttpStatus.BAD_GATEWAY;
      }
    }
    return HttpStatus.BAD_GATEWAY;
  }

  private static String rootCauseName(Throwable error) {
    Throwable root = error;
    while (root.getCause() != null && root.getCause() != root) {
      root = root.getCause();
    }
    return root.getClass().getSimpleName();
  }
}
