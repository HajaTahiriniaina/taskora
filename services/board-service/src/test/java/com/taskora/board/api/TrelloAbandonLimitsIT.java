package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.AbandonApiTestBase;
import com.taskora.board.support.BoardDatabase;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-IMPORT-053 (critique), volet abandon : 4 Mio, 500 fichiers, 255, 1000 et 8 Mio. */
class TrelloAbandonLimitsIT extends AbandonApiTestBase {
  private static final int MAX_BODY = 4 * 1024 * 1024;
  private static final int MAX_DESCRIPTION = 8 * 1024 * 1024;
  private static final String TOO_LARGE = "{\"error\":\"Commande trop volumineuse.\"}";

  /**
   * Envoie exactement {@code sent} (un seul bloc, jamais terminé si {@code length} est négatif) et
   * rend le statut reçu en 15 s, 0 si le service attend la suite : une réponse prouve qu'il n'a pas
   * eu besoin d'un octet de plus.
   */
  private int statusAfter(long length, byte[] sent) {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      socket.setSoTimeout(15_000);
      OutputStream out = socket.getOutputStream();
      out.write(
          ("POST "
                  + ABANDON_PATH
                  + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Type: application/json"
                  + "\r\nX-Internal-Secret: "
                  + SECRET
                  + "\r\n"
                  + (length < 0 ? "Transfer-Encoding: chunked" : "Content-Length: " + length)
                  + "\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      Thread writer =
          Thread.ofVirtual()
              .start(() -> {
                try {
                  if (length < 0) {
                    out.write(
                        (Integer.toHexString(sent.length) + "\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                  }
                  out.write(sent);
                  out.flush();
                } catch (IOException ignored) {
                  // le service a répondu et fermé
                }
              });
      try {
        String status =
            new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                .readLine();
        writer.interrupt();
        return status == null ? 0 : Integer.parseInt(status.split(" ")[1]);
      } catch (SocketTimeoutException e) {
        return 0;
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  @DisplayName("SC-IMPORT-053 corps de 4 Mio exactement : 204")
  void bodyAtTheBound() {
    byte[] whole = padded(List.of(item(CARD_A, 1)), MAX_BODY);

    assertThat(statusAfter(MAX_BODY, whole)).isEqualTo(204);
    assertThat(description(CARD_A)).isEqualTo(TITLE + "\n" + line(1));
  }

  @Test
  @DisplayName("SC-IMPORT-053 4 Mio + 1 : 413 et message exact, rien d'écrit")
  void bodyBeyond() {
    Map<String, Object> before = everything();

    RawExchange r = rawAbandon(padded(List.of(item(CARD_A, 1)), MAX_BODY + 1));

    assertThat(r.status()).as(r.body()).isEqualTo(413);
    assertThat(json(r.body())).isEqualTo(json(TOO_LARGE));
    assertThat(everything()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-053 longueur annoncée de 4 Mio + 1 : 413 avec 0 octet de corps envoyé")
  void announcedBeyond() {
    assertThat(statusAfter(MAX_BODY + 1L, new byte[0])).isEqualTo(413);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-053 corps en blocs : 413 après 4 Mio + 1 octets, sans attendre un octet de plus")
  void chunkedBeyond() {
    byte[] whole = padded(List.of(item(CARD_A, 1)), MAX_BODY + 2);
    byte[] sent = java.util.Arrays.copyOf(whole, MAX_BODY + 1);

    assertThat(statusAfter(-1, sent)).isEqualTo(413);
  }

  @Test
  @DisplayName("SC-IMPORT-053 500 fichiers : 204, 500 lignes")
  void fiveHundredFiles() {
    assertStatus(abandon(items(500)), 204);

    assertThat(description(CARD_A).split("\n")).hasSize(501);
  }

  @Test
  @DisplayName("SC-IMPORT-053 501e fichier : 400 sans attendre la suite, rien d'écrit")
  void fiveHundredAndOneFiles() {
    Map<String, Object> before = everything();
    String full = new String(body(items(501)), StandardCharsets.UTF_8);
    String open = full.substring(0, full.lastIndexOf(']')) + ",";

    assertThat(statusAfter(-1, open.getBytes(StandardCharsets.UTF_8))).isEqualTo(400);
    RawExchange r = rawAbandon(full);
    assertThat(r.status()).as(r.body()).isEqualTo(400);
    assertThat(json(r.body()))
        .isEqualTo(json("{\"error\":\"Le champ \\\"files\\\" est invalide.\"}"));
    assertThat(everything()).isEqualTo(before);
  }

  static Stream<Arguments> atTheBound() {
    return Stream.of(
        Arguments.of("nom de 255", "é".repeat(255), url(1)),
        Arguments.of("nom de 255 hors BMP", "😀".repeat(255), url(1)),
        Arguments.of("URL de 1000", "n", "u".repeat(1000)),
        Arguments.of("nom de 1, URL de 1", "n", "u"),
        Arguments.of("carte INT maximale", "n", "u"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("atTheBound")
  @DisplayName("SC-IMPORT-053 champs à la borne : 204")
  void fieldsAtTheBound(String label, String name, String url) {
    int card = label.startsWith("carte") ? Integer.MAX_VALUE : CARD_A;

    // Appel brut : le validateur de contrat compte en UTF-16, le contrat en caractères.
    RawExchange r = rawAbandon(body(List.of(item(card, name, url))));

    assertThat(r.status()).as(r.body()).isEqualTo(204);
  }

  static Stream<Arguments> invalidItems() {
    return Stream.of(
        Arguments.of(
            "nom de 256",
            "\"cardId\":9001,\"name\":\"" + "n".repeat(256) + "\",\"url\":\"u\"",
            "name"),
        Arguments.of("nom vide", "\"cardId\":9001,\"name\":\"\",\"url\":\"u\"", "name"),
        Arguments.of("nom absent", "\"cardId\":9001,\"url\":\"u\"", "name"),
        Arguments.of("nom non texte", "\"cardId\":9001,\"name\":1,\"url\":\"u\"", "name"),
        Arguments.of(
            "URL de 1001",
            "\"cardId\":9001,\"name\":\"n\",\"url\":\"" + "u".repeat(1001) + "\"",
            "url"),
        Arguments.of("URL vide", "\"cardId\":9001,\"name\":\"n\",\"url\":\"\"", "url"),
        Arguments.of("URL nulle", "\"cardId\":9001,\"name\":\"n\",\"url\":null", "url"),
        Arguments.of("carte zéro", "\"cardId\":0,\"name\":\"n\",\"url\":\"u\"", "cardId"),
        Arguments.of(
            "carte hors INT", "\"cardId\":2147483648,\"name\":\"n\",\"url\":\"u\"", "cardId"),
        Arguments.of(
            "carte en chaîne", "\"cardId\":\"9001\",\"name\":\"n\",\"url\":\"u\"", "cardId"),
        Arguments.of("champ inconnu", "\"cardId\":9001,\"name\":\"n\",\"url\":\"u\",\"x\":1", "x"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidItems")
  @DisplayName("SC-IMPORT-065 élément invalide : 400 avec son chemin, jamais la valeur, rien écrit")
  void invalidItem(String label, String fields, String field) {
    Map<String, Object> before = everything();

    RawExchange r =
        rawAbandon("{\"files\":[{\"cardId\":9001,\"name\":\"n\",\"url\":\"u\"},{" + fields + "}]}");

    assertThat(r.status()).as(r.body()).isEqualTo(400);
    assertThat(json(r.body()))
        .isEqualTo(json("{\"error\":\"Le champ \\\"files[1]." + field + "\\\" est invalide.\"}"));
    assertThat(everything()).isEqualTo(before);
  }

  static Stream<Arguments> invalidBodies() {
    String one = "{\"cardId\":9001,\"name\":\"n\",\"url\":\"u\"}";
    return Stream.of(
        Arguments.of("illisible", "{"),
        Arguments.of("vide", ""),
        Arguments.of("tableau JSON", "[]"),
        Arguments.of("sans files", "{}"),
        Arguments.of("files vide", "{\"files\":[]}"),
        Arguments.of("files non tableau", "{\"files\":{}}"),
        Arguments.of("élément non objet", "{\"files\":[1]}"),
        Arguments.of("champ inconnu", "{\"files\":[" + one + "],\"x\":1}"),
        Arguments.of("suite après l'objet", "{\"files\":[" + one + "]}x"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidBodies")
  @DisplayName("SC-IMPORT-065 corps invalide : 400, rien d'écrit")
  void invalidBody(String label, String body) {
    Map<String, Object> before = everything();

    RawExchange r = rawAbandon(body);

    assertThat(r.status()).as(r.body()).isEqualTo(400);
    assertThat(json(r.body()).get("error").asString())
        .matches("JSON invalide\\.|Le champ \".+\" est invalide\\.");
    assertThat(everything()).isEqualTo(before);
  }

  /** Description ASCII telle que le résultat fasse exactement {@code total} octets. */
  private static void fill(int card, int total) {
    int added = (SEPARATOR + TITLE + "\n" + line(1)).getBytes(StandardCharsets.UTF_8).length;
    BoardDatabase.rootExecute(
        List.of(
            "UPDATE taskora.card SET description = REPEAT('d', "
                + (total - added)
                + ") WHERE id = "
                + card));
  }

  private static long bytes(int card) {
    return count("SELECT LENGTH(description) FROM taskora.card WHERE id = ?", card);
  }

  @Test
  @DisplayName("SC-IMPORT-053 description résultante de 8 Mio exactement : 204")
  void descriptionAtTheBound() {
    fill(CARD_A, MAX_DESCRIPTION);

    assertStatus(abandon(List.of(item(CARD_A, 1))), 204);

    assertThat(bytes(CARD_A)).isEqualTo(MAX_DESCRIPTION);
  }

  @Test
  @DisplayName("SC-IMPORT-053 description résultante de 8 Mio + 1 : 400, rien d'écrit nulle part")
  void descriptionBeyond() {
    fill(CARD_B, MAX_DESCRIPTION + 1);
    Map<String, Object> before = everything();

    RawExchange r = rawAbandon(body(List.of(item(CARD_A, 2), item(CARD_B, 1))));

    assertThat(r.status()).as(r.body()).isEqualTo(400);
    assertThat(json(r.body()).get("error").asString())
        .matches("JSON invalide\\.|Le champ \".+\" est invalide\\.");
    assertThat(everything()).isEqualTo(before);
  }
}
