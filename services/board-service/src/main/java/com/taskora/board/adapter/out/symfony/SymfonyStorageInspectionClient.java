package com.taskora.board.adapter.out.symfony;

import com.taskora.board.application.port.out.StorageInspectionFailedException;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.domain.model.StoredObject;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Client de {@code POST /internal/storage/inspect} (attachment-service, {@code
 * effects.internal.yaml#inspectStorageObjects}, B-ADR-16), secret {@code
 * INTERNAL_SECRET_BOARD_TO_ATTACHMENT} en {@code X-Internal-Secret}, connexion 1 s, réponse 3 s,
 * validation stricte du corps ; tout échec → {@code StorageInspectionFailedException}. Journal sans
 * clé ni nom de fichier.
 */
public class SymfonyStorageInspectionClient implements StorageInspectionPort {
  static final String SECRET_HEADER = "X-Internal-Secret";
  static final String PATH = "/internal/storage/inspect";

  private static final Logger LOG = LoggerFactory.getLogger(SymfonyStorageInspectionClient.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final int OK = 200;

  private final RestClient http;
  private final String secret;

  /** Réponse brute : statut et corps (classe et non record : le corps est un tableau). */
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
   * Crée le client avec les délais de B-ADR-16 (connexion 1 s, réponse 3 s).
   *
   * @param baseUrl adresse interne d'attachment-service
   * @param secret secret de board-service pour attachment-service
   */
  public SymfonyStorageInspectionClient(String baseUrl, String secret) {
    this(baseUrl, secret, Duration.ofSeconds(1), Duration.ofSeconds(3));
  }

  /**
   * Crée le client.
   *
   * @param baseUrl adresse interne d'attachment-service
   * @param secret secret de board-service pour attachment-service
   * @param connectTimeout délai de connexion
   * @param readTimeout délai de réponse
   */
  public SymfonyStorageInspectionClient(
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
  public Map<String, Optional<StoredObject>> inspect(List<String> keys) {
    if (keys.isEmpty()) {
      return Map.of();
    }
    Answer answer;
    try {
      ObjectNode request = JSON.createObjectNode();
      keys.forEach(request.putArray("keys")::add);
      byte[] payload = JSON.writeValueAsBytes(request);
      answer =
          http.post()
              .uri(PATH)
              .contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON)
              .header(SECRET_HEADER, secret)
              .body(payload)
              .exchange(
                  (req, response) ->
                      new Answer(
                          response.getStatusCode().value(), response.getBody().readAllBytes()),
                  true);
    } catch (RuntimeException e) {
      throw failure("appel impossible (" + e.getClass().getSimpleName() + ")");
    }
    if (answer.status() != OK) {
      throw failure("statut " + answer.status());
    }
    return read(answer.body(), keys);
  }

  /** Lecture stricte : une entrée par clé demandée, {@code null} ou {@code {type, size}}. */
  private static Map<String, Optional<StoredObject>> read(byte[] body, List<String> keys) {
    JsonNode root;
    try {
      root = JSON.readTree(body);
    } catch (JacksonException e) {
      throw failure("corps non JSON");
    }
    JsonNode objects = root == null || !root.isObject() ? null : root.get("objects");
    if (objects == null || !objects.isObject()) {
      throw failure("objects absent ou non objet");
    }
    Map<String, Optional<StoredObject>> out = new LinkedHashMap<>();
    for (String key : keys) {
      JsonNode entry = objects.get(key);
      if (entry == null) {
        throw failure("entrée manquante");
      }
      out.put(key, entry(entry));
    }
    return out;
  }

  private static Optional<StoredObject> entry(JsonNode entry) {
    if (entry.isNull()) {
      return Optional.empty();
    }
    if (!entry.isObject()) {
      throw failure("entrée ni null ni objet");
    }
    JsonNode type = entry.get("type");
    JsonNode size = entry.get("size");
    if (type == null || !type.isString()) {
      throw failure("type absent ou non chaîne");
    }
    if (size == null || !size.isIntegralNumber() || !size.canConvertToLong() || size.asLong() < 0) {
      throw failure("taille absente ou invalide");
    }
    return Optional.of(new StoredObject(type.asString(), size.asLong()));
  }

  /** Échec sans clé ni nom de fichier, journalisé en {@code WARN} (cause technique seulement). */
  private static StorageInspectionFailedException failure(String cause) {
    LOG.warn("Inspection du stockage impossible : {}", cause);
    return new StorageInspectionFailedException(cause);
  }
}
