package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-CARD-043 — types des champs JSON (E22, E23, U13) sur les cartes, les listes et le tableau :
 * tous les cas du scénario, plus les variantes (nombre, booléen, tableau, objet, null), donnent 400
 * avec le message du champ, AUCUNE écriture (somme de contrôle des tables et de l'outbox), jamais
 * de 5xx. L'accès est contrôlé avant le corps : un non-membre reçoit 404, jamais un message de
 * validation. Les erreurs sont rendues dans l'ordre des champs du contrat (title, description,
 * dueDate, completed, cover, coverAttachmentId, priority, labelIds).
 */
class JsonTypesIT extends T2ApiTestBase {
  private static final String CARD = Paths.card(T2Fixture.CARD_C);
  private static final String LISTS = Paths.lists(T2Fixture.BOARD);
  private static final String LIST = Paths.list(T2Fixture.LIST_TODO);
  private static final String REORDER = Paths.reorderLists(T2Fixture.BOARD);
  private static final String NEW_CARD = Paths.listCards(T2Fixture.LIST_TODO);
  private static final String BOARD = "/api/boards/" + T2Fixture.BOARD;

  private static final String TITLE_NOT_STRING =
      "Le champ \"title\" doit être une chaîne de caractères.";
  private static final String TITLE_REQUIRED = "Le champ \"title\" est obligatoire.";
  private static final String DESCRIPTION_NOT_STRING =
      "Le champ \"description\" doit être une chaîne de caractères.";
  private static final String COVER_NOT_STRING =
      "Le champ \"cover\" doit être une chaîne de caractères.";
  private static final String COLOR_NOT_STRING =
      "Le champ \"color\" doit être une chaîne de caractères.";
  private static final String COMPLETED_NOT_BOOLEAN =
      "Le champ \"completed\" doit être un booléen.";
  private static final String SHOW_NOT_BOOLEAN =
      "Le champ \"showCardNumbers\" doit être un booléen.";
  private static final String IDS_NOT_ARRAY = "Le champ \"ids\" doit être un tableau.";
  private static final String BAD_COLOR = "Couleur invalide.";
  private static final String LONG_COLOR = "#ec4899ec4899ec4899ec4899";

  private static Arguments c(String method, String path, String body, String message) {
    return Arguments.of(method, path, body, message);
  }

  static Stream<Arguments> cardPatchTypes() {
    return Stream.of(
        // les cas de la spec (SC-CARD-043)
        c("PATCH", CARD, "{\"title\":[\"x\"]}", TITLE_NOT_STRING),
        c("PATCH", CARD, "{\"description\":{\"a\":1}}", DESCRIPTION_NOT_STRING),
        c("PATCH", CARD, "{\"cover\":\"" + LONG_COLOR + "\"}", BAD_COLOR),
        c("PATCH", CARD, "{\"completed\":\"false\"}", COMPLETED_NOT_BOOLEAN),
        // variantes de type
        c("PATCH", CARD, "{\"title\":12}", TITLE_NOT_STRING),
        c("PATCH", CARD, "{\"title\":true}", TITLE_NOT_STRING),
        c("PATCH", CARD, "{\"title\":{\"a\":1}}", TITLE_NOT_STRING),
        c("PATCH", CARD, "{\"title\":null}", TITLE_NOT_STRING),
        c("PATCH", CARD, "{\"title\":1.5}", TITLE_NOT_STRING),
        c("PATCH", CARD, "{\"title\":\"\"}", TITLE_REQUIRED),
        c("PATCH", CARD, "{\"title\":\" \\t\\n \"}", TITLE_REQUIRED),
        c("PATCH", CARD, "{\"description\":12}", DESCRIPTION_NOT_STRING),
        c("PATCH", CARD, "{\"description\":true}", DESCRIPTION_NOT_STRING),
        c("PATCH", CARD, "{\"description\":[\"x\"]}", DESCRIPTION_NOT_STRING),
        c("PATCH", CARD, "{\"cover\":[\"x\"]}", COVER_NOT_STRING),
        c("PATCH", CARD, "{\"cover\":12}", COVER_NOT_STRING),
        c("PATCH", CARD, "{\"cover\":true}", COVER_NOT_STRING),
        c("PATCH", CARD, "{\"cover\":{\"a\":1}}", COVER_NOT_STRING),
        c("PATCH", CARD, "{\"completed\":\"true\"}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"completed\":0}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"completed\":1}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"completed\":null}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"completed\":[]}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"completed\":{}}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"completed\":\"\"}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"priority\":\"critique\"}", "Priorité invalide."),
        c("PATCH", CARD, "{\"priority\":null}", "Priorité invalide."),
        c("PATCH", CARD, "{\"priority\":[\"low\"]}", "Priorité invalide."),
        c("PATCH", CARD, "{\"dueDate\":\"pas-une-date\"}", "Date invalide."),
        c("PATCH", CARD, "{\"dueDate\":[\"2026-12-01\"]}", "Date invalide."),
        c(
            "PATCH",
            CARD,
            "{\"coverAttachmentId\":5003}",
            "Seule une image jointe à cette carte peut servir de couverture."));
  }

  static Stream<Arguments> noPartialWrite() {
    return Stream.of(
        c(
            "PATCH",
            CARD,
            "{\"title\":\"Valide\",\"description\":\"<p>x</p>\",\"completed\":\"false\"}",
            COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"title\":\"Valide\",\"priority\":\"zzz\"}", "Priorité invalide."),
        c("PATCH", CARD, "{\"title\":\"Valide\",\"cover\":\"" + LONG_COLOR + "\"}", BAD_COLOR),
        c(
            "PATCH",
            CARD,
            "{\"title\":\"Valide\",\"dueDate\":\"x\",\"priority\":\"high\"}",
            "Date invalide."),
        c("PATCH", CARD, "{\"labelIds\":[2402],\"completed\":\"false\"}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"description\":\"<p>x</p>\",\"title\":[\"y\"]}", TITLE_NOT_STRING),
        c(
            "PATCH",
            CARD,
            "{\"title\":\"Valide\",\"cover\":[\"x\"],\"labelIds\":[2401]}",
            COVER_NOT_STRING),
        c("PATCH", LIST, "{\"title\":\"Valide\",\"color\":12}", COLOR_NOT_STRING),
        c("PATCH", LIST, "{\"title\":\"Valide\",\"color\":\"" + LONG_COLOR + "\"}", BAD_COLOR),
        c("PATCH", BOARD, "{\"title\":\"Valide\",\"showCardNumbers\":\"0\"}", SHOW_NOT_BOOLEAN),
        c(
            "PATCH",
            BOARD,
            "{\"title\":\"Valide\",\"description\":\"D\",\"showCardNumbers\":null}",
            SHOW_NOT_BOOLEAN));
  }

  static Stream<Arguments> errorOrder() {
    return Stream.of(
        c("PATCH", CARD, "{\"dueDate\":\"x\",\"title\":\"\"}", TITLE_REQUIRED),
        c("PATCH", CARD, "{\"dueDate\":\"x\",\"title\":[\"y\"]}", TITLE_NOT_STRING),
        c("PATCH", CARD, "{\"dueDate\":\"x\",\"description\":12}", DESCRIPTION_NOT_STRING),
        c("PATCH", CARD, "{\"completed\":\"no\",\"dueDate\":\"x\"}", "Date invalide."),
        c("PATCH", CARD, "{\"cover\":[\"x\"],\"completed\":\"no\"}", COMPLETED_NOT_BOOLEAN),
        c("PATCH", CARD, "{\"priority\":\"zz\",\"cover\":[\"x\"]}", COVER_NOT_STRING),
        c("PATCH", CARD, "{\"priority\":\"zz\",\"cover\":\"" + LONG_COLOR + "\"}", BAD_COLOR),
        c(
            "PATCH",
            CARD,
            "{\"priority\":\"zz\",\"coverAttachmentId\":5003}",
            "Seule une image jointe à cette carte peut servir de couverture."),
        c("PATCH", CARD, "{\"priority\":\"zz\",\"labelIds\":[1]}", "Priorité invalide."));
  }

  static Stream<Arguments> listAndBoardTypes() {
    return Stream.of(
        // listes
        c("POST", LISTS, "{\"title\":[\"x\"]}", TITLE_NOT_STRING),
        c("POST", LISTS, "{\"title\":12}", TITLE_NOT_STRING),
        c("POST", LISTS, "{\"title\":true}", TITLE_NOT_STRING),
        c("POST", LISTS, "{\"title\":{\"a\":1}}", TITLE_NOT_STRING),
        c("POST", LISTS, "{\"title\":null}", TITLE_NOT_STRING),
        c("POST", LISTS, "{\"title\":\"\"}", TITLE_REQUIRED),
        c("POST", LISTS, "{}", TITLE_REQUIRED),
        c("PATCH", LIST, "{\"color\":12}", COLOR_NOT_STRING),
        c("PATCH", LIST, "{\"color\":[\"x\"]}", COLOR_NOT_STRING),
        c("PATCH", LIST, "{\"color\":true}", COLOR_NOT_STRING),
        c("PATCH", LIST, "{\"color\":{\"a\":1}}", COLOR_NOT_STRING),
        c("PATCH", LIST, "{\"color\":\"" + LONG_COLOR + "\"}", BAD_COLOR),
        c("PATCH", LIST, "{\"title\":[\"x\"]}", TITLE_NOT_STRING),
        c("PATCH", LIST, "{\"title\":12}", TITLE_NOT_STRING),
        c("PATCH", LIST, "{\"title\":\"\"}", TITLE_REQUIRED),
        c("POST", REORDER, "{\"ids\":\"A\"}", IDS_NOT_ARRAY),
        c("POST", REORDER, "{\"ids\":12}", IDS_NOT_ARRAY),
        c("POST", REORDER, "{\"ids\":true}", IDS_NOT_ARRAY),
        c("POST", REORDER, "{\"ids\":1.5}", IDS_NOT_ARRAY),
        // création de carte
        c("POST", NEW_CARD, "{\"title\":[\"x\"]}", TITLE_NOT_STRING),
        c("POST", NEW_CARD, "{\"title\":12}", TITLE_NOT_STRING),
        c("POST", NEW_CARD, "{\"title\":false}", TITLE_NOT_STRING),
        c("POST", NEW_CARD, "{\"title\":null}", TITLE_NOT_STRING),
        c("POST", NEW_CARD, "{\"title\":\"\"}", TITLE_REQUIRED),
        c("POST", NEW_CARD, "{}", TITLE_REQUIRED),
        // tableau
        c("PATCH", BOARD, "{\"showCardNumbers\":\"0\"}", SHOW_NOT_BOOLEAN),
        c("PATCH", BOARD, "{\"showCardNumbers\":0}", SHOW_NOT_BOOLEAN),
        c("PATCH", BOARD, "{\"showCardNumbers\":1}", SHOW_NOT_BOOLEAN),
        c("PATCH", BOARD, "{\"showCardNumbers\":null}", SHOW_NOT_BOOLEAN),
        c("PATCH", BOARD, "{\"showCardNumbers\":[]}", SHOW_NOT_BOOLEAN),
        c("PATCH", BOARD, "{\"showCardNumbers\":\"false\"}", SHOW_NOT_BOOLEAN),
        c("PATCH", BOARD, "{\"title\":[\"x\"]}", TITLE_NOT_STRING),
        c("PATCH", BOARD, "{\"title\":12}", TITLE_NOT_STRING));
  }

  private void assertRefusedWithoutWriting(
      String method, String path, String body, String message) {
    assertNoWrites(() -> {
      Response r = send(method, owner(), path, body);
      assertThat(r.statusCode()).as("jamais de 5xx : %s", r.asString()).isLessThan(500);
      assertError(r, 400, message);
    });
  }

  @ParameterizedTest(name = "{0} {1} {2}")
  @MethodSource({"cardPatchTypes", "listAndBoardTypes"})
  @DisplayName(
      "SC-CARD-043 — champ JSON du mauvais type ou invalide (cartes, listes, tableau) → 400 avec le message du champ, aucune écriture, jamais de 5xx")
  void wrongTypeIsRefused(String method, String path, String body, String message) {
    assertRefusedWithoutWriting(method, path, body, message);
  }

  @ParameterizedTest(name = "{0} {1} {2}")
  @MethodSource("noPartialWrite")
  @DisplayName(
      "SC-CARD-043 — une erreur sur un champ n'écrit pas les champs valides qui le précèdent (aucune écriture partielle)")
  void noPartialWrites(String method, String path, String body, String message) {
    assertRefusedWithoutWriting(method, path, body, message);
  }

  @ParameterizedTest(name = "{2}")
  @MethodSource("errorOrder")
  @DisplayName(
      "SC-CARD-043 — plusieurs erreurs : la première dans l'ordre des champs du contrat (title, description, dueDate, completed, cover, coverAttachmentId, priority) est renvoyée")
  void firstErrorInContractOrder(String method, String path, String body, String message) {
    assertRefusedWithoutWriting(method, path, body, message);
  }

  @Test
  @DisplayName(
      "SC-CARD-043 — après tous les refus, l'état de la carte, de la liste et du tableau est celui de la fixture (rien n'a bougé)")
  void everythingIsStillAsFixture() {
    cardPatchTypes()
        .forEach(a -> {
          Object[] v = a.get();
          send((String) v[0], owner(), (String) v[1], (String) v[2]);
        });
    assertThat(LotBCards.titleRaw(T2Fixture.CARD_C)).isEqualTo("Carte T2-C");
    assertThat(LotBCards.activitiesSince(7175, T2Fixture.CARD_C)).isEmpty();
    assertInvariantsExceptBigList();
  }

  // ------------------------------------------------------------------ U13 : corps qui n'est pas un
  // objet

  @ParameterizedTest(name = "corps {0}")
  @ValueSource(
      strings = {
        "[]",
        "[1]",
        "\"x\"",
        "42",
        "true",
        "null",
        "{",
        "pas du json",
        "{\"a\":1}{\"b\":2}",
        "{\"title\":\"\\ud800\"}"
      })
  @DisplayName(
      "SC-CARD-043 — corps qui n'est pas un objet JSON valide (tableau, scalaire, null, tronqué, suite, substitut isolé) → 400 « JSON invalide. », aucune écriture, jamais de 5xx")
  void bodyThatIsNotAnObject(String body) {
    for (String[] route :
        new String[][] {
          {"PATCH", CARD},
          {"POST", Paths.assignees(T2Fixture.CARD_C)},
          {"POST", Paths.moveCard(T2Fixture.CARD_C)},
          {"POST", LISTS},
          {"PATCH", LIST},
          {"POST", REORDER},
          {"POST", NEW_CARD},
          {"PATCH", BOARD}
        }) {
      assertRefusedWithoutWriting(route[0], route[1], body, "JSON invalide.");
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-043 — JSON imbriqué sur 2 000 niveaux : 400 « JSON invalide. », pas d'erreur 500 ni de dépassement de pile")
  void deeplyNestedJson() {
    String body = "{\"title\":" + "[".repeat(2000) + "]".repeat(2000) + "}";
    assertRefusedWithoutWriting("PATCH", CARD, body, "JSON invalide.");
  }

  @Test
  @DisplayName(
      "SC-CARD-043 — titre d'un million de caractères : tronqué à 255, 200, jamais d'erreur serveur")
  void hugeTitleIsTruncated() {
    String body = "{\"title\":\"" + "x".repeat(1_000_000) + "\"}";
    Response r = send("PATCH", owner(), CARD, body);
    assertStatus(r, 200);
    assertThat(json(r).get("title").asString()).hasSize(255);
  }

  // ------------------------------------------------------------------ accès avant corps

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("noPartialWrite")
  @DisplayName(
      "SC-CARD-043 — un non-membre reçoit 404 « Ressource introuvable. » (jamais un message de validation) : l'accès est contrôlé avant le corps")
  void nonMemberNeverSeesValidation(String method, String path, String body, String ignored) {
    assertNoWrites(() -> {
      Response r = send(method, nonMember(), path, body);
      assertThat(r.statusCode()).isEqualTo(404);
      assertThat(r.asString()).doesNotContain("champ").doesNotContain("invalide.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-043 — non-membre : réponse indiscernable de celle d'une carte inexistante, même avec un corps invalide")
  void nonMemberResponseEqualsMissingResource() {
    Response outsider = send("PATCH", nonMember(), CARD, "{\"title\":[\"x\"]}");
    Response missing = send("PATCH", nonMember(), Paths.card(99999), "{\"title\":[\"x\"]}");
    assertIndistinguishable(outsider, missing, "non-membre / inexistante avec corps invalide");
    assertError(outsider, 404, "Ressource introuvable.");
    Response notJson = send("PATCH", nonMember(), CARD, "pas du json");
    assertError(notJson, 404, "Ressource introuvable.");
  }
}
