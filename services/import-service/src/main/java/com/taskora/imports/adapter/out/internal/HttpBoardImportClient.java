package com.taskora.imports.adapter.out.internal;

import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.domain.model.TrelloImportCommand;
import java.time.Duration;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** {@code POST /internal/imports/trello} de board-service (I-ADR-3, D-IMP-3). */
public class HttpBoardImportClient implements BoardImportPort {
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(120);

  private final RestClient client;

  /**
   * Crée le client.
   *
   * @param baseUrl adresse interne de board-service
   * @param secret secret import → board
   */
  public HttpBoardImportClient(String baseUrl, String secret) {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(CONNECT_TIMEOUT);
    factory.setReadTimeout(READ_TIMEOUT);
    this.client =
        RestClient.builder()
            .requestFactory(factory)
            .baseUrl(baseUrl)
            .defaultHeader("X-Internal-Secret", secret)
            .build();
  }

  @Override
  public Result apply(TrelloImportCommand command) {
    Result result =
        client
            .post()
            .uri("/internal/imports/trello")
            .contentType(MediaType.APPLICATION_JSON)
            .body(command)
            .retrieve()
            .body(Result.class);
    if (result == null) {
      throw new IllegalStateException("Réponse vide de board-service.");
    }
    return result;
  }
}
