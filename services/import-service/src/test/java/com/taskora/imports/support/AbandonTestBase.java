package com.taskora.imports.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.JsonNode;

/** {@code DELETE /api/boards/{id}/trello-files} : file, appels reçus par board et contrat. */
public abstract class AbandonTestBase extends TransferTestBase {
  public static final int CARD_3 = 70012;

  @AfterEach
  void boardContractRespected() {
    assertThat(BOARD.violations()).as("écarts au contrat d'abandon de board").isEmpty();
  }

  protected HttpResponse<String> abandon(int board) {
    return send(request("DELETE", base(board), ALICE, null));
  }

  /** Abandon du tableau 7001, attendu en 200. */
  protected JsonNode abandonOk() {
    HttpResponse<String> r = abandon(BOARD_ID);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return JSON.readTree(r.body());
  }

  /** Troisième carte du tableau 7001. */
  protected static void thirdCard() {
    ImportDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at,"
                + " list_id, number, board_id) VALUES (70012, 'c', 1, 0, 'none',"
                + " '2026-12-01 10:00:00', 7001, 70012, 7001)"));
  }

  /** {@code count} fichiers répartis sur trois cartes, dans un ordre d'{@code id} entrelacé. */
  protected static void threeCards(int count) {
    thirdCard();
    files(1, count, "pending", 10);
    ImportDatabase.rootExecute(
        List.of(
            "UPDATE taskora.trello_import_file SET card_id = 70010 + MOD(id, 3)"
                + " WHERE board_id = 7001"));
  }

  /** Fichiers non copiés du tableau 7001, triés par carte puis {@code id}, au format du contrat. */
  protected static List<String> expectedItems() {
    return ImportDatabase.query(
            "SELECT card_id, name, url FROM taskora.trello_import_file WHERE board_id = 7001 AND"
                + " status <> 'done' ORDER BY card_id, id")
        .stream()
        .map(AbandonTestBase::item)
        .toList();
  }

  private static String item(Map<String, Object> row) {
    return row.get("card_id") + "|" + row.get("name") + "|" + row.get("url");
  }

  /** Éléments d'une requête d'abandon, dans l'ordre reçu. */
  protected static List<String> items(FakeBoard.Received request) {
    List<String> out = new ArrayList<>();
    for (JsonNode f : JSON.readTree(request.body()).get("files")) {
      out.add(
          f.get("cardId").asLong()
              + "|"
              + f.get("name").asString()
              + "|"
              + f.get("url").asString());
    }
    return out;
  }

  protected static long queued() {
    return ImportDatabase.count(
        "SELECT COUNT(*) FROM taskora.trello_import_file WHERE board_id = 7001 AND status <>"
            + " 'done'");
  }
}
