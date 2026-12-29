package com.taskora.gateway.adapter.in.web;

import org.springframework.http.server.reactive.ServerHttpResponse;
import reactor.core.publisher.Mono;

/** Écriture des corps que la gateway émet elle-même : longueur annoncée, un seul bloc. */
final class ResponseBodies {

  private ResponseBodies() {}

  /**
   * Termine la réponse par ce corps ; statut et en-têtes sont déjà posés.
   *
   * @param response réponse en cours
   * @param body corps entier
   * @return la fin de l'écriture
   */
  static Mono<Void> write(ServerHttpResponse response, byte[] body) {
    response.getHeaders().setContentLength(body.length);
    return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
  }
}
