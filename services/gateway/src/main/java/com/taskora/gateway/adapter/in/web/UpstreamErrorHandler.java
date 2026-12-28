package com.taskora.gateway.adapter.in.web;

import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;
import reactor.netty.channel.AbortedException;
import reactor.netty.http.server.HttpServerResponse;

/**
 * Erreurs émises par la gateway (G-ADR-7) : connexion refusée ou nom inconnu → 502, délai dépassé →
 * 504, aucun amont utilisable → 503, corps {@code {"error":"Erreur interne du serveur."}} sans nom
 * d'hôte ni trace. Hors {@code /api/} : 404 au corps vide. Seul le nom de la classe de l'exception
 * est journalisé.
 *
 * <p>Aucune erreur n'est propagée au-delà : le serveur la journaliserait avec l'URI complète,
 * chaîne de requête comprise (G-ADR-6 point 6). Quand la réponse ne peut plus être remplacée, la
 * connexion est fermée : la réponse tronquée reste détectable par le client.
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
      return abort(exchange, error);
    }
    // L'écriture peut échouer à son tour : Netty a déjà répondu (corps de requête mal formé).
    return reply(exchange, error).onErrorResume(failure -> abort(exchange, failure));
  }

  private static Mono<Void> reply(ServerWebExchange exchange, Throwable error) {
    ServerHttpResponse response = exchange.getResponse();
    if (error instanceof ResponseStatusException status
        && status.getStatusCode().is4xxClientError()) {
      response.setStatusCode(status.getStatusCode());
      return response.setComplete();
    }
    HttpStatusCode status = statusOf(error);
    // Un abandon du client n'accuse pas l'amont dans la surveillance.
    if (isClientAbort(exchange, error)) {
      LOG.info("Abandon du client : {}", rootCauseName(error));
    } else {
      LOG.warn("Erreur amont {} : {}", status.value(), rootCauseName(error));
    }
    response.setStatusCode(status);
    response.getHeaders().set("Content-Type", "application/json");
    response.getHeaders().setContentLength(BODY.length);
    DataBuffer buffer = response.bufferFactory().wrap(BODY);
    return response.writeWith(Mono.just(buffer));
  }

  private static Mono<Void> abort(ServerWebExchange exchange, Throwable error) {
    LOG.warn(
        "Échange interrompu {} {} : {}",
        exchange.getRequest().getMethod(),
        GatewayAttributes.rawPath(exchange),
        rootCauseName(error));
    Object nativeResponse = ServerHttpResponseDecorator.getNativeResponse(exchange.getResponse());
    if (nativeResponse instanceof HttpServerResponse server) {
      server.withConnection(connection -> connection.channel().close());
    }
    return Mono.empty();
  }

  /** Coupure de connexion alors que celle du client est déjà fermée. */
  private static boolean isClientAbort(ServerWebExchange exchange, Throwable error) {
    String message = error instanceof IOException ? error.getMessage() : null;
    boolean interrupted =
        error instanceof AbortedException
            || message != null
                && (message.contains("Connection reset") || message.contains("Broken pipe"));
    Object nativeResponse = ServerHttpResponseDecorator.getNativeResponse(exchange.getResponse());
    if (!interrupted || !(nativeResponse instanceof HttpServerResponse server)) {
      return false;
    }
    AtomicBoolean closed = new AtomicBoolean();
    server.withConnection(connection -> closed.set(!connection.channel().isActive()));
    return closed.get();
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
