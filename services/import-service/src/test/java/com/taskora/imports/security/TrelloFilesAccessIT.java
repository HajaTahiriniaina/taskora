package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.TransferTestBase;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-015 (critique) — accès aux routes {@code trello-files}. La route {@code DELETE} («
 * laisser sur Trello ») vient au lot suivant.
 */
class TrelloFilesAccessIT extends TransferTestBase {
  private static final String NOT_FOUND = "{\"error\":\"Tableau introuvable.\"}";
  private static final String NOT_MANAGER =
      "{\"error\":\"Seuls les administrateurs du tableau peuvent transférer les pièces jointes"
          + " Trello.\"}";
  private static final List<String> ROUTES = List.of("GET ", "POST /transfer", "POST /retry");

  private long pending;
  private long failed;

  @BeforeEach
  void queue() {
    pending = file(1);
    failed = file(2);
    set(failed, "status = 'failed', error = 'x'");
    file(TRASHED_BOARD_ID, 70050, 3, "jete.bin");
    trello(ok("contenu"));
  }

  private HttpResponse<String> call(String route, String board, String email, String body) {
    String[] parts = route.split(" ", 2);
    String payload = parts[1].endsWith("transfer") ? body : null;
    return send(
        request(parts[0], "/api/boards/" + board + "/trello-files" + parts[1], email, payload));
  }

  private List<Map<String, Object>> queueRows() {
    return ImportDatabase.query(
        "SELECT id, status, error, attachment_id FROM taskora.trello_import_file ORDER BY id");
  }

  private static Stream<Arguments> cross(List<Arguments> cases) {
    List<Arguments> out = new ArrayList<>();
    for (String route : ROUTES) {
      for (Arguments c : cases) {
        out.add(Arguments.of(route, c.get()[0], c.get()[1], c.get()[2], c.get()[3]));
      }
    }
    return out.stream();
  }

  static Stream<Arguments> refused() {
    return cross(
        List.of(
            Arguments.of("non-membre", ZOE, "7001", "404"),
            Arguments.of("membre", BOB, "7001", "403"),
            Arguments.of("tableau à la corbeille", ALICE, "7005", "404"),
            Arguments.of("tableau absent", ALICE, "999999", "404"),
            Arguments.of("identifiant zéro", ALICE, "0", "404"),
            Arguments.of("identifiant hors INT", ALICE, "2147483648", "404"),
            Arguments.of("identifiant démesuré", ALICE, "99999999999999999999", "404"),
            Arguments.of("tableau d'un autre", ALICE, "7002", "404")));
  }

  @ParameterizedTest(name = "{0} — {1}")
  @MethodSource("refused")
  @DisplayName("SC-IMPORT-015 refus : 404 ou 403 exact, file intacte, ni Trello ni attachment")
  void refusals(String route, String label, String email, String board, String expected) {
    List<Map<String, Object>> before = queueRows();

    HttpResponse<String> r = call(route, board, email, CREDENTIALS);

    assertThat(r.statusCode()).as("%s : %s", label, r.body()).isEqualTo(Integer.parseInt(expected));
    assertThat(tree(r.body())).isEqualTo(tree("403".equals(expected) ? NOT_MANAGER : NOT_FOUND));
    assertThat(queueRows()).isEqualTo(before);
    assertThat(claims()).isZero();
    assertThat(downloads()).isZero();
    assertThat(ATTACHMENT.connections()).isZero();
  }

  static Stream<Arguments> managers() {
    return ROUTES.stream().flatMap(r -> Stream.of(Arguments.of(r, ALICE), Arguments.of(r, ELODIE)));
  }

  @ParameterizedTest(name = "{0} — {1}")
  @MethodSource("managers")
  @DisplayName("SC-IMPORT-015 propriétaire et administrateur : 200")
  void managersAllowed(String route, String email) {
    HttpResponse<String> r = call(route, "7001", email, CREDENTIALS);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(tree(r.body()).get("total").asInt()).isEqualTo(2);
  }

  static Stream<Arguments> order() {
    return Stream.of(
        Arguments.of(ZOE, "7001", "{illisible", 404),
        Arguments.of(BOB, "7001", "{illisible", 403),
        Arguments.of(BOB, "7001", "{}", 403),
        Arguments.of(ALICE, "7005", "{}", 404),
        Arguments.of(ALICE, "7001", "{}", 400));
  }

  @ParameterizedTest(name = "{0} {1} {2}")
  @MethodSource("order")
  @DisplayName("SC-IMPORT-015 l'accès précède le contrôle du corps")
  void accessBeforeBody(String email, String board, String body, int expected) {
    assertThat(call("POST /transfer", board, email, body).statusCode()).isEqualTo(expected);
  }

  static Stream<Arguments> unauthenticated() {
    return ROUTES.stream()
        .flatMap(r ->
            Stream.of(
                Arguments.of(r, "absent", null),
                Arguments.of(r, "expiré", "Bearer " + Jwt.expired(ALICE)),
                Arguments.of(r, "falsifié", "Bearer " + Jwt.tampered(ALICE))));
  }

  @ParameterizedTest(name = "{0} — {1}")
  @MethodSource("unauthenticated")
  @DisplayName("SC-IMPORT-015 sans jeton valide : 401 Lexik, rien touché")
  void withoutToken(String route, String label, String authorization) {
    String[] parts = route.split(" ", 2);
    HttpRequest.Builder b =
        HttpRequest.newBuilder(
                java.net.URI.create("http://localhost:" + port + base(BOARD_ID) + parts[1]))
            .method(parts[0], HttpRequest.BodyPublishers.noBody());
    if (authorization != null) {
      b.header("Authorization", authorization);
    }
    List<Map<String, Object>> before = queueRows();

    HttpResponse<String> r = send(b.build());

    assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
    assertThat(tree(r.body()).get("code").asInt()).isEqualTo(401);
    assertThat(r.headers().firstValue("WWW-Authenticate")).contains("Bearer");
    assertThat(queueRows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-015 le 401 est rendu sans lire le corps")
  void unauthenticatedBodyNotRead() {
    assertThat(raw(base(BOARD_ID) + "/transfer", null, 20_000_000L, new byte[0]))
        .startsWith("HTTP/1.1 401");
  }

  @Test
  @DisplayName("SC-IMPORT-015 DELETE sans jeton : jamais servi, file intacte (lot suivant)")
  void deleteWithoutTokenNeverServed() {
    List<Map<String, Object>> before = queueRows();
    assertThat(send(request("DELETE", base(BOARD_ID), null, null)).statusCode()).isIn(401, 404);
    assertThat(queueRows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-015 un tableau ne traite que ses fichiers (pas d'IDOR)")
  void onlyTheBoardsFiles() {
    long other = file(OTHER_BOARD_ID, 70020, 9, "autre.bin");
    set(other, "status = 'pending'");

    assertThat(call("POST /transfer", "7002", ZOE, CREDENTIALS).statusCode()).isEqualTo(200);

    assertRow(other, "done", null);
    assertRow(pending, "pending", null);
    assertRow(failed, "failed", "x");
    assertThat(downloads()).isEqualTo(1);
  }
}
