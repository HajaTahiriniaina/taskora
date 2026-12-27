package com.taskora.board.support;

import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;

/**
 * Base de {@code POST /internal/imports/trello/{boardId}/abandon} : jeu d'import complété de trois
 * cartes du tableau 101 et d'une carte du tableau 103.
 */
public abstract class AbandonApiTestBase extends ImportApiTestBase {
  public static final int ABANDON_BOARD = 101;
  public static final int CARD_A = 9001;
  public static final int CARD_B = 9002;
  public static final int CARD_C = 9003;
  public static final int FOREIGN_CARD = 9101;
  public static final int GONE_CARD = 999_999;
  public static final String ABANDON_PATH =
      "/internal/imports/trello/" + ABANDON_BOARD + "/abandon";
  public static final String TITLE = "Pièces jointes restées sur Trello :";
  public static final String SEPARATOR = "\n\n---\n";

  @BeforeEach
  void abandonCards() {
    BoardDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES (9001, 'L', 0,"
                + " 101), (9103, 'L', 0, 103)",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at,"
                + " list_id, number, board_id) VALUES "
                + row(CARD_A, 9001, 101)
                + ", "
                + row(CARD_B, 9001, 101)
                + ", "
                + row(CARD_C, 9001, 101)
                + ", "
                + row(FOREIGN_CARD, 9103, 103)));
  }

  private static String row(int id, int list, int board) {
    return "("
        + id
        + ", 'c', 0, 0, 'none', '2026-12-01 10:00:00', "
        + list
        + ", "
        + id
        + ", "
        + board
        + ")";
  }

  public static String url(int n) {
    return "https://trello.com/1/cards/"
        + "c".repeat(24)
        + "/attachments/"
        + String.format("%024x", n)
        + "/download/f"
        + n
        + ".bin";
  }

  public static Map<String, Object> item(int cardId, String name, String url) {
    return ImportCommands.obj("cardId", cardId, "name", name, "url", url);
  }

  public static Map<String, Object> item(int cardId, int n) {
    return item(cardId, "f" + n + ".bin", url(n));
  }

  public static String line(int n) {
    return "- [f" + n + ".bin](" + url(n) + ")";
  }

  public static byte[] body(List<?> files) {
    return ImportCommands.bytes(ImportCommands.obj("files", files));
  }

  public static List<Object> items(int count) {
    List<Object> out = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      out.add(item(CARD_A, n));
    }
    return out;
  }

  /** Complété d'espaces avant l'accolade finale jusqu'à la taille exacte. */
  public static byte[] padded(List<?> files, int size) {
    byte[] json = body(files);
    byte[] out = new byte[size];
    Arrays.fill(out, (byte) ' ');
    System.arraycopy(json, 0, out, 0, json.length - 1);
    out[size - 1] = '}';
    return out;
  }

  /** Appel avec le bon secret, requête et réponse validées contre le contrat. */
  protected Response abandon(List<?> files) {
    return internal()
        .contentType("application/json")
        .header("X-Internal-Secret", SECRET)
        .body(body(files))
        .post(ABANDON_PATH);
  }

  /** Appel brut : pour les corps que le contrat refuse. */
  protected RawExchange rawAbandon(String body) {
    return rawInternal("POST", ABANDON_PATH, SECRET, null, body);
  }

  protected RawExchange rawAbandon(byte[] body) {
    return rawAbandon(new String(body, StandardCharsets.UTF_8));
  }

  protected static void describe(int card, String description) {
    try (var c = BoardDatabase.rootConnection();
        var ps = c.prepareStatement("UPDATE taskora.card SET description = ? WHERE id = ?")) {
      ps.setString(1, description);
      ps.setInt(2, card);
      ps.executeUpdate();
    } catch (java.sql.SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  protected static String description(int card) {
    return (String)
        BoardDatabase.query("SELECT description FROM taskora.card WHERE id = ?", card)
            .getFirst()
            .get("description");
  }

  /** Tout sauf les descriptions des cartes. */
  protected static Map<String, Object> allButDescriptions() {
    Map<String, Object> out = everything();
    out.remove("card");
    out.remove("taskora.card");
    out.put(
        "cartes sans description",
        BoardDatabase.query("SELECT * FROM taskora.card ORDER BY id").stream()
            .map(r -> {
              var copy = new java.util.LinkedHashMap<>(r);
              copy.remove("description");
              return copy.toString();
            })
            .toList());
    return out;
  }
}
