package com.taskora.board.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Symfony simulé (WireMock, serveur partagé de {@link SymfonyStub}) pour {@code POST
 * /internal/storage/release} (symfony.internal.yaml#releaseStorageKeys, T5). Sans déclaration,
 * WireMock répond 404 (rejouable). {@link SymfonyStub#reset()} efface ces réponses avant chaque
 * test.
 */
public final class StorageReleaseStub {
  public static final String RELEASE = "/internal/storage/release";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private StorageReleaseStub() {}

  /** Répond 200 {@code {"released": n, "skipped": m}}. */
  public static void ok(int released, int skipped) {
    raw(200, "{\"released\":" + released + ",\"skipped\":" + skipped + "}", 0);
  }

  /** Répond 200 conforme après {@code delayMillis}. */
  public static void okAfter(int delayMillis) {
    raw(200, "{\"released\":1,\"skipped\":0}", delayMillis);
  }

  /** Réponse brute. */
  public static void raw(int status, String body, int delayMillis) {
    SymfonyStub.server()
        .stubFor(
            post(urlEqualTo(RELEASE))
                .willReturn(
                    aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)
                        .withFixedDelay(delayMillis)));
  }

  /** Coupe la connexion sans réponse. */
  public static void connectionReset() {
    SymfonyStub.server()
        .stubFor(
            post(urlEqualTo(RELEASE))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
  }

  /** Requêtes reçues, dans l'ordre. */
  public static List<LoggedRequest> requests() {
    return SymfonyStub.server().findAll(postRequestedFor(urlEqualTo(RELEASE)));
  }

  /** Corps JSON des requêtes reçues. */
  public static List<JsonNode> bodies() {
    List<JsonNode> out = new ArrayList<>();
    for (LoggedRequest r : requests()) {
      out.add(JSON.readTree(r.getBodyAsString()));
    }
    return out;
  }

  /** Toutes les clés reçues, dans l'ordre des requêtes. */
  public static List<String> keys() {
    List<String> out = new ArrayList<>();
    for (JsonNode b : bodies()) {
      b.get("keys").forEach(k -> out.add(k.asText()));
    }
    return out;
  }
}
