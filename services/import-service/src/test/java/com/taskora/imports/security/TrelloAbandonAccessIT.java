package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.AbandonTestBase;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.Jwt;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-015 (critique), route {@code DELETE} ; SC-IMPORT-053 : son corps n'est jamais lu. */
class TrelloAbandonAccessIT extends AbandonTestBase {
  private static final String NOT_FOUND = "{\"error\":\"Tableau introuvable.\"}";
  private static final String NOT_MANAGER =
      "{\"error\":\"Seuls les administrateurs du tableau peuvent transférer les pièces jointes"
          + " Trello.\"}";

  @BeforeEach
  void queue() {
    file(1);
    set(file(2), "status = 'failed', error = 'x'");
    file(TRASHED_BOARD_ID, 70050, 3, "jete.bin");
  }

  private List<Map<String, Object>> rows() {
    return ImportDatabase.query(
        "SELECT id, status, error, attachment_id FROM taskora.trello_import_file ORDER BY id");
  }

  private void assertUntouched(List<Map<String, Object>> before) {
    assertThat(rows()).isEqualTo(before);
    assertThat(claims()).isZero();
    assertThat(BOARD.connections()).isZero();
    assertThat(downloads()).isZero();
    assertThat(ATTACHMENT.connections()).isZero();
  }

  static Stream<Arguments> refused() {
    return Stream.of(
        Arguments.of("non-membre", ZOE, "7001", 404),
        Arguments.of("membre", BOB, "7001", 403),
        Arguments.of("tableau à la corbeille", ALICE, "7005", 404),
        Arguments.of("tableau absent", ALICE, "999999", 404),
        Arguments.of("identifiant zéro", ALICE, "0", 404),
        Arguments.of("identifiant hors INT", ALICE, "2147483648", 404),
        Arguments.of("identifiant démesuré", ALICE, "99999999999999999999", 404),
        Arguments.of("tableau d'un autre", ALICE, "7002", 404));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refused")
  @DisplayName("SC-IMPORT-015 DELETE refusé : 404 ou 403 exact, file intacte, aucun appel")
  void refusals(String label, String email, String board, int expected) {
    List<Map<String, Object>> before = rows();

    HttpResponse<String> r =
        send(request("DELETE", "/api/boards/" + board + "/trello-files", email, null));

    assertThat(r.statusCode()).as(r.body()).isEqualTo(expected);
    assertThat(tree(r.body())).isEqualTo(tree(expected == 403 ? NOT_MANAGER : NOT_FOUND));
    assertUntouched(before);
  }

  @ParameterizedTest
  @ValueSource(strings = {ALICE, ELODIE})
  @DisplayName("SC-IMPORT-015 DELETE du propriétaire et de l'administrateur : 200")
  void managers(String email) {
    HttpResponse<String> r = send(request("DELETE", base(BOARD_ID), email, null));

    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(tree(r.body()).get("total").asInt()).isZero();
    assertThat(BOARD.requests()).hasSize(1);
  }

  static Stream<Arguments> tokens() {
    return Stream.of(
        Arguments.of("absent", null),
        Arguments.of("expiré", "Bearer " + Jwt.expired(ALICE)),
        Arguments.of("falsifié", "Bearer " + Jwt.tampered(ALICE)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("tokens")
  @DisplayName("SC-IMPORT-015 DELETE sans jeton valide : 401 Lexik, rien touché")
  void withoutToken(String label, String authorization) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + base(BOARD_ID))).DELETE();
    if (authorization != null) {
      b.header("Authorization", authorization);
    }
    List<Map<String, Object>> before = rows();

    HttpResponse<String> r = send(b.build());

    assertThat(r.statusCode()).as(r.body()).isEqualTo(401);
    assertThat(r.headers().firstValue("WWW-Authenticate")).contains("Bearer");
    assertUntouched(before);
  }

  @Test
  @DisplayName("SC-IMPORT-015 DELETE ne touche que le tableau de la route (pas d'IDOR)")
  void onlyTheBoardsFiles() {
    long other = file(OTHER_BOARD_ID, 70020, 9, "autre.bin");

    HttpResponse<String> r = send(request("DELETE", base(OTHER_BOARD_ID), ZOE, null));

    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(items(BOARD.requests().getFirst())).singleElement().asString().contains("autre.bin");
    assertThat(queued()).isEqualTo(2);
    assertThat(
            ImportDatabase.count(
                "SELECT COUNT(*) FROM taskora.trello_import_file WHERE id = ?", other))
        .isZero();
  }

  /** En-têtes seuls, 20 Mo annoncés, 0 octet envoyé ; réponse reçue en 15 s, {@code ""} sinon. */
  private String rawDelete(String email, String contentType) {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      socket.setSoTimeout(15_000);
      socket
          .getOutputStream()
          .write(
              ("DELETE "
                      + base(BOARD_ID)
                      + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Type: "
                      + contentType
                      + "\r\nContent-Length: 20000000\r\nAuthorization: Bearer "
                      + Jwt.symfony(email)
                      + "\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      try {
        InputStream in = socket.getInputStream();
        for (int b = in.read(); b >= 0 && b != '\n'; b = in.read()) {
          out.write(b);
        }
      } catch (SocketTimeoutException ignored) {
        // le service attend le corps
      }
      return out.toString(StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"application/json", "application/x-www-form-urlencoded"})
  @DisplayName("SC-IMPORT-053 DELETE avec jeton : réponse sans un octet du corps annoncé")
  void bodyNeverRead(String contentType) {
    assertThat(rawDelete(ALICE, contentType)).startsWith("HTTP/1.1 200");
    assertThat(queued()).isZero();
  }
}
