package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.AbandonApiTestBase;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** SC-IMPORT-065 (critique) — secret d'import seul, identifiant de tableau, journaux. */
@ExtendWith(OutputCaptureExtension.class)
class TrelloAbandonAccessIT extends AbandonApiTestBase {
  private static final String DENIED = "{\"error\":\"Accès interne refusé.\"}";
  private static final List<String> PATHS =
      List.of(ABANDON_PATH, "/%69nternal/imports/trello/101/abandon");

  private String valid() {
    return new String(body(List.of(item(CARD_A, 1))), StandardCharsets.UTF_8);
  }

  static Stream<Arguments> refused() {
    List<Arguments> out = new ArrayList<>();
    for (String path : PATHS) {
      out.add(Arguments.of(path, "absent", null));
      out.add(Arguments.of(path, "vide", ""));
      out.add(Arguments.of(path, "identity", IDENTITY_TO_BOARD_SECRET));
      out.add(Arguments.of(path, "board-to-symfony", BOARD_TO_SYMFONY_SECRET));
      out.add(Arguments.of(path, "tronqué", SECRET.substring(1)));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} — {1}")
  @MethodSource("refused")
  @DisplayName("SC-IMPORT-065 autre secret : 401, rien d'écrit")
  void otherSecrets(String path, String label, String secret) {
    Map<String, Object> before = everything();

    RawExchange r = rawInternal("POST", path, secret, null, valid());

    assertThat(r.status()).as(r.body()).isEqualTo(401);
    assertThat(json(r.body())).isEqualTo(json(DENIED));
    assertThat(everything()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-065 un JWT ne remplace pas le secret")
  void jwt() {
    assertThat(rawInternal("POST", ABANDON_PATH, null, alice(), valid()).status()).isEqualTo(401);
  }

  @Test
  @DisplayName("SC-IMPORT-065 sans secret : 401 rendu sans un octet du corps annoncé")
  void deniedWithoutReadingTheBody() throws IOException {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      socket.setSoTimeout(15_000);
      socket
          .getOutputStream()
          .write(
              ("POST "
                      + ABANDON_PATH
                      + " HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nContent-Length:"
                      + " 4000000\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
      assertThat(
              new BufferedReader(
                      new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                  .readLine())
          .contains(" 401");
    } catch (java.net.SocketTimeoutException e) {
      throw new UncheckedIOException("le service attend le corps", e);
    }
  }

  @Test
  @DisplayName("SC-IMPORT-065 bon secret, chemin encodé : 204")
  void encodedPath() {
    RawExchange r = rawInternal("POST", PATHS.get(1), SECRET, null, valid());

    assertThat(r.status()).as(r.body()).isEqualTo(204);
    assertThat(r.body()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "2147483648", "-1", "abc"})
  @DisplayName("SC-IMPORT-065 identifiant de tableau hors bornes : refusé, rien d'écrit")
  void boardIdOutOfRange(String id) {
    Map<String, Object> before = everything();

    RawExchange r =
        rawInternal("POST", "/internal/imports/trello/" + id + "/abandon", SECRET, null, valid());

    assertThat(r.status()).as(r.body()).isIn(400, 404);
    assertThat(everything()).isEqualTo(before);
    assertThat(rawInternal("POST", ABANDON_PATH, SECRET, null, valid()).status())
        .as("témoin : la route existe")
        .isEqualTo(204);
  }

  @Test
  @DisplayName("SC-IMPORT-065 carte du tableau 101 visée par le tableau 103 : 400, rien d'écrit")
  void otherBoardInPath() {
    Map<String, Object> before = everything();

    RawExchange r =
        rawInternal("POST", "/internal/imports/trello/103/abandon", SECRET, null, valid());

    assertThat(r.status()).as(r.body()).isEqualTo(400);
    assertThat(everything()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-065 ni nom, ni URL, ni secret dans les journaux (succès et refus)")
  void nothingLogged(CapturedOutput output) {
    String marker = "MARQUE-ABANDON-JOURNAUX";
    List<Object> ok = List.of(item(CARD_A, marker, "https://" + marker + ".test/u"));
    int before = output.getAll().length();

    assertThat(rawAbandon(body(ok)).status()).isEqualTo(204);
    assertThat(
            rawAbandon(body(List.of(item(FOREIGN_CARD, marker, "https://" + marker + ".test/v"))))
                .status())
        .isEqualTo(400);

    assertThat(output.getAll().substring(before)).doesNotContain(marker, SECRET);
  }
}
