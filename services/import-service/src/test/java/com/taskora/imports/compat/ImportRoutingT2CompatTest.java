package com.taskora.imports.compat;

import static com.taskora.imports.compat.ImportCompatStack.IMPORT;
import static com.taskora.imports.compat.ImportCompatStack.JSON;
import static com.taskora.imports.compat.ImportCompatStack.MARKER;
import static com.taskora.imports.compat.ImportCompatStack.SYMFONY;
import static com.taskora.imports.compat.ImportCompatStack.WEB;
import static com.taskora.imports.compat.ImportCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.compat.T1MirrorSeed.Twins;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-066 (critique) — routage de T2 à travers nginx : passe E ({@code
 * -Dcompat.import.t2=import}), puis retour ({@code api}, défaut). Les routes de T1 suivent leur clé
 * ({@code compat.import.t1}). Aucun appel à Trello : le transfert est joué avec des identifiants
 * mal formés, refusés avant tout appel sortant. L'abandon appelle board-service par l'écoute 8088.
 */
@Tag("compat")
class ImportRoutingT2CompatTest {
  private static final String CREDENTIALS = "{\"key\":\"x\",\"token\":\"y\"}";

  private static Twins twins;

  @BeforeAll
  static void account() {
    twins = T1MirrorSeed.seed();
  }

  private static String marker(String tranche) {
    String upstream = System.getProperty("compat.import." + tranche, "api");
    assertThat(upstream).isIn("api", "import");
    return "import".equals(upstream) ? "import" : null;
  }

  private static Response importReference() {
    Response r =
        ImportCompatStack.importExport(WEB, twins.service(), T1MirrorSeed.resource("reference"));
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    return r;
  }

  private static JsonNode state(String base, long boardId) {
    return ImportCompatStack.get(base, twins.service(), "/api/boards/" + boardId + "/trello-files");
  }

  private static Response call(String method, String path, String body, int status) {
    RequestSpecification spec = as(WEB, twins.service());
    if (body != null) {
      spec = spec.contentType("application/json").body(body);
    }
    Response r = spec.request(method, path);
    assertThat(r.statusCode()).as("%s %s : %s", method, path, r.asString()).isEqualTo(status);
    return r;
  }

  @Test
  @DisplayName("SC-IMPORT-066 les 2 routes de T1 suivent leur clé, pas celle de T2")
  void t1RoutesFollowTheirOwnKey() {
    assertThat(importReference().getHeader(MARKER)).isEqualTo(marker("t1"));
    assertThat(call("POST", "/api/import/trello/check", CREDENTIALS, 400).getHeader(MARKER))
        .isEqualTo(marker("t1"));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-066 les 4 routes de T2 suivent la clé T2 ; état lu identique des deux côtés, avant et"
          + " après l'abandon")
  void t2RoutesFollowTheKey() {
    long boardId = JSON.readTree(importReference().asString()).get("boardId").asLong();
    String files = "/api/boards/" + boardId + "/trello-files";

    Response read = call("GET", files, null, 200);
    assertThat(read.getHeader(MARKER)).isEqualTo(marker("t2"));
    JsonNode before = JSON.readTree(read.asString());
    assertThat(before.get("pending").asInt()).isPositive();
    assertThat(state(SYMFONY, boardId)).isEqualTo(before);
    assertThat(state(IMPORT, boardId)).isEqualTo(before);

    assertThat(call("POST", files + "/transfer", CREDENTIALS, 400).getHeader(MARKER))
        .isEqualTo(marker("t2"));
    assertThat(call("POST", files + "/retry", null, 200).getHeader(MARKER)).isEqualTo(marker("t2"));
    assertThat(call("DELETE", files, null, 200).getHeader(MARKER)).isEqualTo(marker("t2"));

    JsonNode after = state(WEB, boardId);
    assertThat(after.get("pending").asInt()).isZero();
    assertThat(state(SYMFONY, boardId)).isEqualTo(after);
    assertThat(state(IMPORT, boardId)).isEqualTo(after);
  }
}
