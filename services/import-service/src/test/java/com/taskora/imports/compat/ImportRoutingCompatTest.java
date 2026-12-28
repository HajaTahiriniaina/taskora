package com.taskora.imports.compat;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-IMPORT-017 (critique) — aucune route basculée en T0 : les 6 routes d'import sont servies par
 * Symfony avec {@code IMPORT_T1_UPSTREAM} et {@code IMPORT_T2_UPSTREAM} absents ou {@code api:80},
 * même avec {@code IMPORT_ROUTING_MARKER=on} sur import-service ; {@code /internal/**} n'est pas
 * servi. Exécuté par le job {@code import-compat} de Manuel sur une pile jetable ({@code -Pcompat})
 * ; les vérifications de {@code taskora-upstream} sont faites dans le job. Jamais d'appel à Trello
 * : toutes les requêtes ci-dessous sont refusées par Symfony avant tout appel sortant.
 */
@Tag("compat")
class ImportRoutingCompatTest {
  private static final String SYMFONY = CompatTarget.require("compat.symfony.url");
  private static final String WEB = CompatTarget.require("compat.web.url");
  private static final String CLAIM = CompatTarget.require("compat.claim.url");
  private static final String IMPORT = CompatTarget.require("compat.import.url");
  private static final String MARKER = "X-Taskora-Backend";

  private static String token;

  private static RequestSpecification as(String base, String jwt) {
    RequestSpecification spec =
        given().baseUri(base).urlEncodingEnabled(false).redirects().follow(false);
    return jwt == null ? spec : spec.header("Authorization", "Bearer " + jwt);
  }

  @BeforeAll
  static void account() {
    String body =
        "{\"name\":\"Routage import\",\"email\":\"import-compat-"
            + UUID.randomUUID()
            + "@exemple.test\",\"password\":\"motdepasse-compat-"
            + UUID.randomUUID()
            + "\"}";
    Response r =
        as(SYMFONY, null).contentType("application/json").body(body).post("/api/auth/register");
    assertThat(r.statusCode()).as("inscription : %s", r.asString()).isEqualTo(201);
    token = JsonMapper.builder().build().readTree(r.asString()).get("token").asString();
  }

  private static boolean isJson(Response r) {
    return String.valueOf(r.getContentType()).startsWith("application/json");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-017 t0AllOnSymfony : les 6 routes d'import servies par Symfony, sans marqueur import")
  void t0AllOnSymfony() {
    List<String[]> routes =
        List.of(
            new String[] {"POST", "/api/import/trello/check", "{\"key\":\"x\",\"token\":\"y\"}"},
            new String[] {"POST", "/api/import/trello", null},
            new String[] {"GET", "/api/boards/999999/trello-files", null},
            new String[] {
              "POST", "/api/boards/999999/trello-files/transfer", "{\"key\":\"x\",\"token\":\"y\"}"
            },
            new String[] {"POST", "/api/boards/999999/trello-files/retry", null},
            new String[] {"DELETE", "/api/boards/999999/trello-files", null});
    for (String[] route : routes) {
      RequestSpecification spec = as(WEB, token);
      if (route[2] != null) {
        spec = spec.contentType("application/json").body(route[2]);
      }
      Response r = spec.request(route[0], route[1]);
      assertThat(r.getHeader(MARKER)).as("%s %s", route[0], route[1]).isNull();
      assertThat(r.statusCode()).as("%s %s", route[0], route[1]).isBetween(400, 499);
      assertThat(isJson(r)).as("%s %s servi par l'application (JSON)", route[0], route[1]).isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-017 la vérification d'identifiants mal formés est refusée par Symfony (400, message exact)")
  void checkMalformedAnsweredBySymfony() {
    Response r =
        as(WEB, token)
            .contentType("application/json")
            .body("{\"key\":\"x\",\"token\":\"y\"}")
            .post("/api/import/trello/check");
    assertThat(r.statusCode()).isEqualTo(400);
    assertThat(JsonMapper.builder().build().readTree(r.asString()).get("error").asString())
        .isEqualTo("Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.");
    assertThat(r.getHeader(MARKER)).isNull();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-017 routes internes : 404 JSON sur l'écoute 80, chemins fermés de 8088 en 404, import-service ne sert aucune route interne")
  void internalNotExposed() {
    Response web =
        as(WEB, null).contentType("application/json").body("{}").post("/internal/imports/trello");
    assertThat(web.statusCode()).isEqualTo(404);
    assertThat(isJson(web)).isTrue();
    assertThat(web.getHeader(MARKER)).isNull();
    // 8088 relaie POST /internal/imports/files et .../trello/<id>/abandon (import T2) : tout le
    // voisinage reste fermé.
    List<String[]> closed =
        List.of(
            new String[] {"GET", "/internal/imports/files"},
            new String[] {"POST", "/internal/imports/files/"},
            new String[] {"POST", "/internal/imports/filesX"},
            new String[] {"GET", "/internal/imports/trello/1/abandon"},
            new String[] {"POST", "/internal/imports/trello/abc/abandon"},
            new String[] {"POST", "/internal/imports/trello/1/abandon/"},
            new String[] {"POST", "/internal/imports"});
    for (String[] route : closed) {
      Response claim = as(CLAIM, null).request(route[0], route[1]);
      assertThat(claim.statusCode()).as("8088 %s %s", route[0], route[1]).isEqualTo(404);
    }
    Response direct =
        as(IMPORT, null)
            .contentType("application/json")
            .body("{}")
            .post("/internal/imports/trello");
    assertThat(direct.statusCode()).isEqualTo(404);
    assertThat(isJson(direct)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-017 import-service démarré mais non routé : sans JWT, 401 ; jamais de réponse métier")
  void importServiceNotRoutedRefusesAnonymous() {
    Response r =
        as(IMPORT, null)
            .contentType("application/json")
            .body("{}")
            .post("/api/import/trello/check");
    assertThat(r.statusCode()).isIn(401, 404);
    assertThat(r.asString()).doesNotContain("fullName");
  }
}
