package com.taskora.board.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Symfony simulé (WireMock, serveur partagé de {@link SymfonyStub}) pour {@code POST
 * /internal/storage/inspect} (symfony.internal.yaml#inspectStorageObjects, T4). Le test déclare la
 * table du stockage ({@link #objects}) : la réponse contient toutes les entrées déclarées (objet ou
 * {@code null}) ; une entrée non demandée est ignorée par board-service (contrat), une clé demandée
 * mais non déclarée manque à la réponse (non conforme → 503). Sans déclaration, WireMock répond 404
 * (non conforme).
 *
 * <p>{@link SymfonyStub#reset()} (appelé avant chaque test par {@link ApiTestBase}) efface ces
 * réponses.
 */
public final class StorageInspectionStub {
  public static final String INSPECT = "/internal/storage/inspect";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private StorageInspectionStub() {}

  /** Objet du stockage : type MIME et taille (octets). */
  public record Obj(String type, long size) {}

  /** Table du stockage : clé → objet, ou {@code null} pour un objet absent. */
  public static Map<String, Obj> table() {
    return new LinkedHashMap<>();
  }

  /** Corps {@code {"objects":{…}}} de la table. */
  public static String body(Map<String, Obj> table) {
    ObjectNode root = JSON.createObjectNode();
    ObjectNode objects = root.putObject("objects");
    table.forEach((key, o) -> {
      if (o == null) {
        objects.putNull(key);
      } else {
        ObjectNode n = objects.putObject(key);
        n.put("type", o.type());
        n.put("size", o.size());
      }
    });
    return JSON.writeValueAsString(root);
  }

  /** Répond 200 avec la table. */
  public static void objects(Map<String, Obj> table) {
    raw(200, body(table), 0);
  }

  /** Répond 200 avec la table après {@code delayMillis}. */
  public static void objectsAfter(Map<String, Obj> table, int delayMillis) {
    raw(200, body(table), delayMillis);
  }

  /** Réponse brute (statut, corps JSON ou non). */
  public static void raw(int status, String body, int delayMillis) {
    SymfonyStub.server()
        .stubFor(
            post(urlEqualTo(INSPECT))
                .willReturn(
                    aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body)
                        .withFixedDelay(delayMillis)));
  }

  /** Coupure réseau (connexion réinitialisée). */
  public static void fault(Fault fault) {
    SymfonyStub.server()
        .stubFor(post(urlEqualTo(INSPECT)).willReturn(aResponse().withFault(fault)));
  }

  /** Appels d'inspection reçus. */
  public static List<LoggedRequest> calls() {
    return SymfonyStub.server().findAll(postRequestedFor(urlEqualTo(INSPECT)));
  }

  /** Clés demandées par chaque appel, dans l'ordre du corps. */
  public static List<List<String>> requestedKeys() {
    List<List<String>> out = new ArrayList<>();
    for (LoggedRequest r : calls()) {
      JsonNode body = JSON.readTree(r.getBodyAsString());
      List<String> keys = new ArrayList<>();
      body.get("keys").forEach(k -> keys.add(k.asString()));
      out.add(keys);
    }
    return out;
  }
}
