package com.taskora.board.security;

import static com.taskora.board.support.Fixture.ALICE_EMAIL;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-MOB-031 — la copie refuse exactement comme {@code GET /api/boards/{id}} (statut, corps,
 * en-têtes), même avec le bon {@code ETag} ou {@code *} : jamais 304 sans accès.
 */
class BoardSnapshotAccessIT extends T2ApiTestBase {
  private static final String BOARD = "/api/boards/" + T2Fixture.BOARD;

  private void assertSameRefusal(String token, String boardPath, int status, String etag) {
    Response expected = get(token, boardPath);
    assertStatus(expected, status);
    for (String condition : new String[] {null, etag, "W/" + etag, "*"}) {
      RequestSpecification spec = api(token);
      if (condition != null) {
        spec = spec.header("If-None-Match", condition);
      }
      Response r = spec.get(boardPath + "/snapshot");
      assertThat(r.statusCode()).as("If-None-Match: %s", condition).isEqualTo(status);
      assertThat(r.asString()).isEqualTo(expected.asString());
      assertThat(r.getHeader("ETag")).isNull();
      for (String name : List.of("Content-Type", "Cache-Control", "WWW-Authenticate", "Vary")) {
        assertThat(r.getHeaders().getValues(name))
            .as(name)
            .isEqualTo(expected.getHeaders().getValues(name));
      }
    }
  }

  private String etagOf(String token) {
    Response r = get(token, BOARD + "/snapshot");
    assertStatus(r, 200);
    return r.getHeader("ETag");
  }

  @Test
  @DisplayName("SC-MOB-031 — non-membre : même 404, même avec le bon ETag")
  void strangerIsRefused() {
    assertSameRefusal(nonMember(), BOARD, 404, etagOf(member()));
  }

  @Test
  @DisplayName("SC-MOB-031 — membre retiré : son propre ETag ne lui sert plus à rien")
  void removedMember() {
    String etag = etagOf(member());
    BoardDatabase.rootExecute(
        "DELETE FROM taskora.board_member WHERE board_id = ? AND user_id = ?",
        T2Fixture.BOARD,
        Fixture.CARLA);

    assertSameRefusal(member(), BOARD, 404, etag);
  }

  @Test
  @DisplayName("SC-MOB-031 — tableau mis à la corbeille : même 404 pour le membre et le non-membre")
  void trashedBoard() {
    String etag = etagOf(owner());
    BoardDatabase.rootExecute(
        "UPDATE taskora.board SET deleted_at = '2026-11-27 10:00:00' WHERE id = ?",
        T2Fixture.BOARD);

    assertSameRefusal(owner(), BOARD, 404, etag);
    assertSameRefusal(nonMember(), BOARD, 404, etag);
  }

  @ParameterizedTest(name = "id {0}")
  @ValueSource(strings = {"999999", "0", "-1", "abc", "2101x", "99999999999999999999"})
  @DisplayName("SC-MOB-031 — tableau absent ou identifiant illisible : même 404")
  void absentBoard(String id) {
    assertSameRefusal(owner(), "/api/boards/" + id, 404, etagOf(owner()));
  }

  static Stream<Arguments> badTokens() {
    return Stream.of(
        Arguments.of("absent", (Supplier<String>) () -> null),
        Arguments.of("signature fausse", (Supplier<String>) () -> TOKENS.badSignature(ALICE_EMAIL)),
        Arguments.of("expiré", (Supplier<String>) () -> TOKENS.expired(ALICE_EMAIL)));
  }

  @ParameterizedTest(name = "jeton {0}")
  @MethodSource("badTokens")
  @DisplayName("SC-MOB-031 — jeton absent ou faux : même 401, même avec le bon ETag")
  void badToken(String name, Supplier<String> token) {
    assertSameRefusal(token.get(), BOARD, 401, etagOf(owner()));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
  @DisplayName("SC-MOB-031 — lecture seule : toute autre méthode est refusée")
  void readOnly(String method) {
    assertThat(raw(method, owner(), BOARD + "/snapshot", null).status()).isEqualTo(405);
  }
}
