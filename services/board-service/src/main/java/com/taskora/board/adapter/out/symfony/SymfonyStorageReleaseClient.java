package com.taskora.board.adapter.out.symfony;

import com.taskora.board.application.port.out.DeliveryOutcome;
import com.taskora.board.application.port.out.StorageReleasePort;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Client de {@code POST /internal/storage/release} (attachment-service, {@code
 * effects.internal.yaml#releaseStorageKeys}, B-ADR-17 point 7), secret {@code
 * INTERNAL_SECRET_BOARD_TO_ATTACHMENT} en {@code X-Internal-Secret}, connexion 1 s, réponse 20 s (5
 * 000 clés = 5 {@code DeleteObjects}). 200 conforme ({@code released} et {@code skipped} entiers
 * positifs ou nuls) → livré ; 400, 401, 409 → échec définitif ; 404, autres statuts, 5xx, délai,
 * réseau, 200 non conforme → rejouable. Ni exception ni clé dans le journal.
 */
public class SymfonyStorageReleaseClient implements StorageReleasePort {
  static final String SECRET_HEADER = "X-Internal-Secret";
  static final String PATH = "/internal/storage/release";

  private static final Logger LOG = LoggerFactory.getLogger(SymfonyStorageReleaseClient.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final int OK = 200;

  private final RestClient http;
  private final String secret;

  /** Réponse brute : statut et corps. */
  private static final class Answer {
    private final int status;
    private final byte[] body;

    Answer(int status, byte[] body) {
      this.status = status;
      this.body = body;
    }

    int status() {
      return status;
    }

    byte[] body() {
      return body;
    }
  }

  /**
   * Crée le client avec les délais de B-ADR-17 (connexion 1 s, réponse 20 s).
   *
   * @param baseUrl adresse interne d'attachment-service
   * @param secret secret de board-service pour attachment-service
   */
  public SymfonyStorageReleaseClient(String baseUrl, String secret) {
    this(baseUrl, secret, Duration.ofSeconds(1), Duration.ofSeconds(20));
  }

  /**
   * Crée le client.
   *
   * @param baseUrl adresse interne d'attachment-service
   * @param secret secret de board-service pour attachment-service
   * @param connectTimeout délai de connexion
   * @param readTimeout délai de réponse
   */
  public SymfonyStorageReleaseClient(
      String baseUrl, String secret, Duration connectTimeout, Duration readTimeout) {
    HttpClient client =
        HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
    factory.setReadTimeout(readTimeout);
    this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    this.secret = secret;
  }

  @Override
  public DeliveryOutcome release(String payloadJson) {
    Answer answer;
    try {
      answer =
          http.post()
              .uri(PATH)
              .contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON)
              .header(SECRET_HEADER, secret)
              .body(payloadJson.getBytes(StandardCharsets.UTF_8))
              .exchange(
                  (req, response) ->
                      new Answer(
                          response.getStatusCode().value(), response.getBody().readAllBytes()),
                  true);
    } catch (RuntimeException e) {
      LOG.warn("Libération des clés : appel impossible ({})", e.getClass().getSimpleName());
      return DeliveryOutcome.RETRYABLE_FAILURE;
    }
    int status = answer.status();
    if (status == OK) {
      return conforming(answer.body())
          ? DeliveryOutcome.DELIVERED
          : DeliveryOutcome.RETRYABLE_FAILURE;
    }
    if (status == 400 || status == 401 || status == 409) {
      return DeliveryOutcome.PERMANENT_FAILURE;
    }
    return DeliveryOutcome.RETRYABLE_FAILURE;
  }

  /** {@code {"released": n, "skipped": m}} avec {@code n} et {@code m} entiers {@code >= 0}. */
  private static boolean conforming(byte[] body) {
    JsonNode root;
    try {
      root = JSON.readTree(body);
    } catch (JacksonException e) {
      LOG.warn("Libération des clés : réponse 200 non JSON");
      return false;
    }
    boolean valid =
        root != null && root.isObject() && count(root, "released") && count(root, "skipped");
    if (!valid) {
      LOG.warn("Libération des clés : réponse 200 non conforme");
    }
    return valid;
  }

  private static boolean count(JsonNode root, String field) {
    JsonNode value = root.get(field);
    return value != null
        && value.isIntegralNumber()
        && value.canConvertToLong()
        && value.asLong() >= 0;
  }
}
