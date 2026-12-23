package com.taskora.imports.compat;

import static com.taskora.imports.compat.ImportCompatStack.JSON;
import static com.taskora.imports.compat.ImportCompatStack.MARKER;
import static com.taskora.imports.compat.ImportCompatStack.SYMFONY;
import static com.taskora.imports.compat.ImportCompatStack.WEB;
import static com.taskora.imports.compat.ImportCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.compat.BoardSnapshot.Window;
import com.taskora.imports.compat.ImportCompatStack.Account;
import com.taskora.imports.compat.T1MirrorSeed.Twins;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-052 (critique) — routage de T1 à travers nginx : passe B ({@code
 * -Dcompat.import.t1=import}) ; le même test vaut pour {@code api} (défaut).
 */
@Tag("compat")
class ImportRoutingT1CompatTest {
  private static final String CREDENTIALS = "{\"key\":\"x\",\"token\":\"y\"}";
  private static final String MALFORMED =
      "Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.";

  private static Twins twins;
  private static Imported viaWeb;
  private static Imported viaSymfony;

  /** Tableau importé et réponse de l'import. */
  private record Imported(Response response, Account importer, Window window) {
    long boardId() {
      return JSON.readTree(response.asString()).get("boardId").asLong();
    }

    JsonNode report() {
      return JSON.readTree(response.asString()).get("report");
    }
  }

  private static Imported importReference(String base, Account account) {
    Instant start = Instant.now();
    Response r = ImportCompatStack.importExport(base, account, T1MirrorSeed.resource("reference"));
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    return new Imported(r, account, Window.around(start, Instant.now()));
  }

  @BeforeAll
  static void importOnBothSides() {
    twins = T1MirrorSeed.seed();
    viaWeb = importReference(WEB, twins.service());
    viaSymfony = importReference(SYMFONY, twins.symfony());
  }

  private static String t1Marker() {
    String upstream = System.getProperty("compat.import.t1", "api");
    assertThat(upstream).isIn("api", "import");
    return "import".equals(upstream) ? "import" : null;
  }

  @Test
  @DisplayName("SC-IMPORT-052 POST /api/import/trello suit la clé T1")
  void importFollowsTheKey() {
    assertThat(viaWeb.response().getHeader(MARKER)).isEqualTo(t1Marker());
  }

  @Test
  @DisplayName("SC-IMPORT-052 POST /api/import/trello/check suit la clé T1, même réponse")
  void checkFollowsTheKey() {
    Response r =
        as(WEB, twins.service())
            .contentType("application/json")
            .body(CREDENTIALS)
            .post("/api/import/trello/check");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(400);
    assertThat(JSON.readTree(r.asString()).get("error").asString()).isEqualTo(MALFORMED);
    assertThat(r.getHeader(MARKER)).isEqualTo(t1Marker());
  }

  static Stream<Arguments> t2Routes() {
    return Stream.of(
        Arguments.of("GET", "", null, 200),
        Arguments.of("POST", "/transfer", CREDENTIALS, 400),
        Arguments.of("POST", "/retry", null, 200),
        Arguments.of("DELETE", "", null, 200));
  }

  @ParameterizedTest(name = "{0} trello-files{1}")
  @MethodSource("t2Routes")
  @DisplayName("SC-IMPORT-052 les 4 routes de T2 restent sur Symfony, sur un tableau importé")
  void t2StaysOnSymfony(String method, String suffix, String body, int status) {
    // « DELETE » abandonne les fichiers : sur un tableau à part, les autres lectures n'en
    // dépendent pas.
    long boardId =
        "DELETE".equals(method)
            ? importReference(WEB, twins.service()).boardId()
            : viaWeb.boardId();
    RequestSpecification spec = as(WEB, twins.service());
    if (body != null) {
      spec = spec.contentType("application/json").body(body);
    }
    Response r = spec.request(method, "/api/boards/" + boardId + "/trello-files" + suffix);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(status);
    assertThat(r.getHeader(MARKER)).isNull();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-052 le tableau importé par l'amont de T1 est lu par Symfony comme celui qu'il"
          + " importe lui-même : rapport, tables et lectures GET")
  void readIdentically() {
    assertThat(BoardSnapshot.firstDifference("rapport", viaSymfony.report(), viaWeb.report()))
        .isNull();
    BoardSnapshot symfony = snapshot(viaSymfony);
    BoardSnapshot routed = snapshot(viaWeb);
    assertThat(BoardSnapshot.firstDifference("tables", symfony.tables(), routed.tables())).isNull();
    assertThat(BoardSnapshot.firstDifference("GET", symfony.reads(), routed.reads())).isNull();
  }

  private static BoardSnapshot snapshot(Imported imported) {
    return BoardSnapshot.read(imported.boardId(), imported.importer(), imported.window(), Map.of());
  }

  @Test
  @DisplayName("SC-IMPORT-052 Symfony écrit à la suite sur le tableau importé par l'amont de T1")
  void symfonyWritesOnTheImportedBoard() {
    // Un tableau à part : « lu à l'identique » ne doit pas dépendre de l'ordre des tests.
    Imported own = importReference(WEB, twins.service());
    long list =
        ImportCompatStack.count(
            "SELECT id FROM board_list WHERE board_id = ? AND archived_at IS NULL"
                + " ORDER BY position LIMIT 1",
            own.boardId());
    Response r =
        as(WEB, twins.service())
            .contentType("application/json")
            .body("{\"title\":\"Suite\"}")
            .post("/api/lists/" + list + "/cards");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    assertThat(JSON.readTree(r.asString()).get("number").asLong())
        .isEqualTo(own.report().get("nextCardNumber").asLong());
  }

  static List<String> internalPaths() {
    return List.of("/internal/imports/trello", "/internal/imports/files");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("internalPaths")
  @DisplayName("SC-IMPORT-052 la commutation n'expose aucune route interne sur l'écoute 80")
  void internalStaysClosed(String path) {
    Response r = as(WEB, null).contentType("application/json").body("{}").post(path);
    assertThat(r.statusCode()).isEqualTo(404);
    assertThat(r.getHeader(MARKER)).isNull();
  }
}
