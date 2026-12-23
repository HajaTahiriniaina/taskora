package com.taskora.imports.api;

import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.ImportWebTestBase;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-039, troisième contre-revue, vu de l'utilisateur : 400, board jamais appelé. */
class ImportThirdReviewIT extends ImportWebTestBase {
  private void assertRefused(Map<String, Object> export) {
    HttpResponse<String> r = importFile(Exports.bytes(export));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
    assertThat(json(r)).isEqualTo(JSON.valueToTree(Map.of("error", Fixtures.NOT_AN_EXPORT)));
    assertThat(BOARD.connections()).as("aucun appel à board").isZero();
    HttpResponse<String> next = importFile(Exports.bytes(Exports.oneCard()));
    assertThat(next.statusCode()).as("service sain : " + next.body()).isEqualTo(201);
  }

  private static Map<String, Object> renamed(Object oldName) {
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action("updateCard", obj("old", obj("name", oldName))));
    return export;
  }

  @SuppressWarnings("unchecked")
  @Test
  @DisplayName("SC-IMPORT-039 — M3 : 200 000 liens de pièces jointes : 400, board jamais appelé")
  void tooManyLinks() {
    Map<String, Object> export = Exports.oneCard();
    List<Object> links = arr();
    for (int i = 0; i < 200_000; i++) {
      links.add(obj("url", "x"));
    }
    ((Map<String, Object>) array(export, "cards").getFirst()).put("attachments", links);
    assertRefused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — 200 001 membres non rapprochés : 400, board jamais appelé")
  void tooManyUnmatched() {
    Map<String, Object> export = Exports.oneCard();
    for (int i = 0; i <= 200_000; i++) {
      array(export, "members").add(obj("id", "m" + i, "fullName", "n"));
    }
    assertRefused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — clé de 17 000 « € » dans data.old.name : 400, board jamais appelé")
  void keyBoardWouldRefuse() {
    assertRefused(renamed(obj("€".repeat(17_000), 0)));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — clé de data de 50 000 octets UTF-8 : importée (201)")
  void keyAtTheLimit() {
    HttpResponse<String> r = importFile(Exports.bytes(renamed(obj("€".repeat(16_666) + "aa", 0))));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
  }
}
