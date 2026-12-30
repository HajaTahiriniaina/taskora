package com.taskora.board.adapter.out.symfony;

import com.taskora.board.application.port.out.ThumbnailPort;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Client de {@code POST /internal/attachments/{id}/thumbnail} (attachment-service,
 * effects.internal.yaml, {@code ensureThumbnail}, B-ADR-14 point 7), secret {@code
 * INTERNAL_SECRET_BOARD_TO_ATTACHMENT} (U12, jamais un jeton d'utilisateur), connexion 1 s, lecture
 * 4 s. Appelé <b>avant</b> la transaction. Tout échec — délai dépassé, connexion coupée, statut
 * autre que 200, corps illisible ou sans {@code thumbKey} — donne {@link Optional#empty()} :
 * l'original sert de couverture. Le journal ({@code WARN}) ne contient ni nom de fichier, ni titre,
 * ni corps de réponse.
 */
public class SymfonyThumbnailClient implements ThumbnailPort {
  static final String SECRET_HEADER = "X-Internal-Secret";

  private static final Logger LOG = LoggerFactory.getLogger(SymfonyThumbnailClient.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final RestClient http;
  private final String secret;

  /**
   * Crée le client avec les délais de B-ADR-14.
   *
   * @param baseUrl adresse interne d'attachment-service
   * @param secret secret de board-service pour attachment-service
   */
  public SymfonyThumbnailClient(String baseUrl, String secret) {
    this(baseUrl, secret, Duration.ofSeconds(1), Duration.ofSeconds(4));
  }

  /**
   * Crée le client.
   *
   * @param baseUrl adresse interne d'attachment-service
   * @param secret secret de board-service pour attachment-service
   * @param connectTimeout délai de connexion
   * @param readTimeout délai de réponse
   */
  public SymfonyThumbnailClient(
      String baseUrl, String secret, Duration connectTimeout, Duration readTimeout) {
    HttpClient client =
        HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
    factory.setReadTimeout(readTimeout);
    this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    this.secret = secret;
  }

  @Override
  public Optional<String> ensureThumbnail(int attachmentId) {
    try {
      byte[] body =
          http.post()
              .uri("/internal/attachments/{id}/thumbnail", attachmentId)
              .accept(MediaType.APPLICATION_JSON)
              .header(SECRET_HEADER, secret)
              .exchange(
                  (request, response) ->
                      response.getStatusCode().is2xxSuccessful()
                          ? response.getBody().readAllBytes()
                          : new byte[0],
                  true);
      return thumbKey(body);
    } catch (RuntimeException e) {
      LOG.warn("Miniature indisponible, l'original sert de couverture : {}", cause(e));
      return Optional.empty();
    }
  }

  private static Optional<String> thumbKey(byte[] body) {
    if (body.length == 0) {
      LOG.warn("Miniature indisponible, l'original sert de couverture : réponse vide ou refusée");
      return Optional.empty();
    }
    JsonNode answer = JSON.readTree(body);
    JsonNode key = answer.isObject() ? answer.get("thumbKey") : null;
    return key != null && key.isString() && !key.asString().isEmpty()
        ? Optional.of(key.asString())
        : Optional.empty();
  }

  /** Classe de l'exception seulement : son message peut citer l'URL ou des données. */
  private static String cause(RuntimeException e) {
    return e.getClass().getSimpleName();
  }
}
