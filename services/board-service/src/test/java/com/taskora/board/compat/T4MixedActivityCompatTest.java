package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.compat.T4Compat.Upload;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-ACTIVITY-008 (T4) — activités {@code attachment {name}} écrites par les deux amonts pour des
 * fichiers postés dans des commentaires (noms non ASCII, {@code /} impossible dans un nom de clé
 * mais présent dans l'alt, guillemets, emoji, U+00A0) : historique lu à l'identique par les deux
 * amonts, mêmes {@code data} pour un même nom quel que soit l'écrivain. Les OCTETS de {@code
 * activity.data} (R5) sont prouvés contre l'oracle PHP par {@code CommentFilesIT}.
 *
 * <p>Joué avec {@code -Dcompat.t4.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t4.enabled", matches = "true")
class T4MixedActivityCompatTest {
  private static final List<String> NAMES =
      List.of("Été « q » / \"x\"", "😀 emoji.png", "nom insécable", "漢字");

  static Account alice;
  static int card;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Historique T4");
    int board = T2Compat.createBoard(SYMFONY, alice, "Historique T4");
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Carte historique T4").get("id").asInt();
    for (String base : new String[] {SYMFONY, BOARD}) {
      for (String name : NAMES) {
        Upload u = T4Compat.uploadPng(alice, "f.png");
        T4Compat.comment(
            base, alice, card, "<p><img src=\"" + u.url() + "\" alt=\"" + escape(name) + "\"></p>");
      }
    }
  }

  private static String escape(String s) {
    return s.replace("&", "&amp;").replace("\"", "&quot;");
  }

  private static List<String> attachmentNames(String base) {
    JsonNode activity =
        CompatStack.json(
            CompatStack.send(base, alice, "GET", "/api/cards/" + card + "/activity", null));
    JsonNode items = activity.has("items") ? activity.get("items") : activity;
    List<String> out = new ArrayList<>();
    for (JsonNode a : items) {
      if ("attachment".equals(a.get("type").asString())) {
        out.add(a.get("data").get("name").asString());
      }
    }
    return out;
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-008 (T4) — historique des pièces jointes de commentaire écrit par les deux amonts : même lecture des deux côtés, mêmes data pour un même nom")
  void sameActivityBothWays() {
    T2Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity", null);
    List<String> names = attachmentNames(SYMFONY);
    assertThat(names).hasSize(2 * NAMES.size());
    List<String> expected = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      expected.addAll(NAMES);
    }
    assertThat(names).containsExactlyInAnyOrderElementsOf(expected);
    assertThat(attachmentNames(BOARD)).isEqualTo(names);
  }
}
