package com.taskora.imports.api;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.MEMBER_ID;
import static com.taskora.imports.support.Exports.MIB;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.arr;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.card;
import static com.taskora.imports.support.Exports.checklist;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.ImportWebTestBase;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** {@code POST /api/import/trello} sur Tomcat réel : SC-IMPORT-003, 005, 039, 040. */
class ImportHttpIT extends ImportWebTestBase {
  private static final String MISSING = "Fichier manquant ou trop volumineux (20 Mo max).";
  private static final String TOO_BIG = "Fichier trop volumineux (20 Mo max).";
  private static final String INVALID_JSON = "JSON invalide.";

  private static void assertRefused(HttpResponse<String> r, String message) {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
    assertThat(json(r)).isEqualTo(JSON.valueToTree(Map.of("error", message)));
    assertThat(BOARD.connections()).as("aucun appel à board").isZero();
  }

  private static byte[] utf8(String text) {
    return text.getBytes(StandardCharsets.UTF_8);
  }

  @Test
  @DisplayName("SC-IMPORT-003 — export valide : 201 {boardId, report}, un seul appel à board")
  void created() {
    HttpResponse<String> r = importFile(Exports.bytes(Exports.oneCard()));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    assertThat(json(r).get("boardId").asInt()).isEqualTo(77);
    assertThat(json(r).get("report").get("cardLinks").asInt()).isEqualTo(3);
    assertThat(json(r).get("report").get("cards").asInt()).isEqualTo(1);
    assertThat(BOARD.requests()).hasSize(1);
    JsonNode command = JSON.readTree(BOARD.requests().getFirst().text());
    assertThat(command.get("ownerId").asLong()).isEqualTo(ALICE_ID);
  }

  @Test
  @DisplayName("SC-IMPORT-003 — 20 Mio exactement : accepté")
  void exactlyTwentyMebibytes() {
    HttpResponse<String> r = importFile(Exports.padded(Exports.oneCard(), 20 * MIB));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
  }

  @ParameterizedTest(name = "{0} octets")
  @MethodSource("tooLarge")
  @DisplayName("SC-IMPORT-003 — au-delà de 20 Mio (et de la limite multipart) : 400, jamais 413")
  void tooLargeFile(int size) {
    assertRefused(importFile(Exports.padded(Exports.oneCard(), size)), TOO_BIG);
  }

  static Stream<Integer> tooLarge() {
    return Stream.of(20 * MIB + 1, 25 * MIB);
  }

  @Test
  @DisplayName("SC-IMPORT-003 — champ « file » absent : 400")
  void missingField() {
    HttpResponse<String> r = send(upload(token(), multipart("autre", "export.json", utf8("{}"))));
    assertRefused(r, MISSING);
  }

  static Stream<Arguments> refusedContents() {
    return Stream.of(
        Arguments.of("bonjour", INVALID_JSON),
        Arguments.of("{\"name\":\"\\ud800\",\"lists\":[],\"cards\":[]}", INVALID_JSON),
        Arguments.of("[]", Fixtures.NOT_AN_EXPORT),
        Arguments.of("{\"name\":\"x\",\"cards\":[]}", Fixtures.NOT_AN_EXPORT));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refusedContents")
  @DisplayName("SC-IMPORT-003 — contenu refusé : 400 avec le message exact, aucun effet")
  void refusedContent(String content, String message) {
    assertRefused(importFile(utf8(content)), message);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-005 — rapprochement parmi les seuls voisins ; parité PHP (« elodie durand » ≠ « Élodie Durand »)")
  void membersMatchedAmongNeighboursOnly() {
    Map<String, Object> export = Exports.oneCard();
    array(export, "members").add(obj("id", "m1", "fullName", "bob  LEMOINE"));
    array(export, "members").add(obj("id", "m2", "fullName", "elodie durand"));
    array(export, "members").add(obj("id", "m3", "fullName", "Zoë Nobody"));
    HttpResponse<String> r = importFile(Exports.bytes(export));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    JsonNode report = json(r).get("report");
    assertThat(report.get("membersMatched")).isEqualTo(JSON.valueToTree(arr("Bob Lemoine")));
    assertThat(report.get("membersUnmatched"))
        .isEqualTo(JSON.valueToTree(arr("elodie durand", "Zoë Nobody")));
    JsonNode command = JSON.readTree(BOARD.requests().getFirst().text());
    assertThat(command.get("memberIds")).isEqualTo(JSON.valueToTree(arr(7002)));
  }

  private void assertStillServing() {
    HttpResponse<String> r = importFile(Exports.bytes(Exports.oneCard()));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    assertThat(BOARD.requests()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — plus de 5 000 000 jetons : 400 JSON invalide., board jamais appelé, service sain")
  void tokenBomb() {
    String content =
        "{\"name\":\"x\",\"lists\":[],\"cards\":[],\"x\":[" + "0,".repeat(5_000_000) + "0]}";
    assertRefused(importFile(utf8(content)), INVALID_JSON);
    assertStillServing();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — 2 000 cartes de même id × 2 000 éléments : 400, board jamais appelé, service sain")
  void multiplicationBomb() {
    Map<String, Object> export = Exports.export("Bombe");
    for (int i = 1; i <= 2_000; i++) {
      array(export, "cards").add(card(CARD_ID, i));
    }
    array(export, "checklists").add(checklist(CARD_ID, 2_000));
    assertRefused(importFile(Exports.bytes(export)), Fixtures.NOT_AN_EXPORT);
    assertStillServing();
  }

  @Test
  @DisplayName("SC-IMPORT-039 — 200 001 éléments produits : 400, board jamais appelé")
  void elementBomb() {
    Map<String, Object> export = Exports.oneCard();
    array(export, "checklists").add(checklist(CARD_ID, 199_999));
    assertRefused(importFile(Exports.bytes(export)), Fixtures.NOT_AN_EXPORT);
    assertStillServing();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-040 — nom de 1 Mio repris par 100 actions (commande > 64 Mio) : 400, aucune connexion vers board")
  void commandOverSixtyFourMebibytes() {
    Map<String, Object> export = Exports.oneCard();
    array(export, "members").add(obj("id", MEMBER_ID, "fullName", "n".repeat(MIB)));
    for (int i = 0; i < 100; i++) {
      array(export, "actions").add(action("addMemberToCard", obj("idMember", MEMBER_ID)));
    }
    assertRefused(importFile(Exports.bytes(export)), Fixtures.NOT_AN_EXPORT);
    assertStillServing();
  }
}
