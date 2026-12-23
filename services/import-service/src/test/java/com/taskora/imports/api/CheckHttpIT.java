package com.taskora.imports.api;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.TrelloSimulator;
import com.taskora.imports.support.TrelloTestCredentials;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-007 — {@code POST /api/import/trello/check} avec un vrai jeton Taskora. */
class CheckHttpIT extends ImportWebTestBase {
  private static final String PATH = "/1/members/me";
  private static final String BODY =
      "{\"key\":\""
          + TrelloTestCredentials.KEY
          + "\",\"token\":\""
          + TrelloTestCredentials.TOKEN
          + "\"}";

  private static void trelloAnswers(int status, String body) {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(status).withBody(body)));
  }

  private static void assertError(HttpResponse<String> r, int status, String message) {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
    assertThat(json(r)).isEqualTo(JSON.valueToTree(Map.of("error", message)));
  }

  @Test
  @DisplayName("SC-IMPORT-007 — identifiants valides : 200 {fullName, username}")
  void ok() {
    trelloAnswers(200, "{\"fullName\":\"Alice T\",\"username\":\"alicet\"}");
    HttpResponse<String> r = check(token(), BODY);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(json(r))
        .isEqualTo(JSON.valueToTree(Map.of("fullName", "Alice T", "username", "alicet")));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"", "{}", "{\"key\":\"x\",\"token\":\"y\"}"})
  @DisplayName("SC-IMPORT-007 — identifiants mal formés : 400, Trello jamais appelé")
  void malformed(String body) {
    assertError(
        check(token(), body),
        400,
        "Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.");
    assertThat(TrelloSimulator.SERVER.getAllServeEvents()).isEmpty();
  }

  @Test
  @DisplayName("SC-IMPORT-007 — jeton refusé par Trello : 422, jamais 401")
  void rejected() {
    trelloAnswers(401, "invalid token");
    assertError(
        check(token(), BODY),
        422,
        "Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau jeton.");
  }

  @Test
  @DisplayName("SC-IMPORT-007 — Trello en erreur : 502 avec son statut")
  void trelloError() {
    trelloAnswers(500, "boom");
    assertError(
        check(token(), BODY),
        502,
        "Trello ne répond pas correctement (HTTP 500). Réessayez plus tard.");
  }

  @Test
  @DisplayName("SC-IMPORT-007 — panne réseau (EI7) : 502 sans statut")
  void network() {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathEqualTo(PATH))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    assertError(
        check(token(), BODY), 502, "Trello ne répond pas correctement. Réessayez plus tard.");
  }

  @Test
  @DisplayName("SC-IMPORT-007 — corps de plus de 64 Kio : 400 JSON invalide. (I-ADR-11)")
  void bodyTooLarge() {
    String body = BODY.substring(0, BODY.length() - 1) + ",\"x\":\"" + "a".repeat(65_536) + "\"}";
    assertError(check(token(), body), 400, "JSON invalide.");
    assertThat(TrelloSimulator.SERVER.getAllServeEvents()).isEmpty();
  }
}
