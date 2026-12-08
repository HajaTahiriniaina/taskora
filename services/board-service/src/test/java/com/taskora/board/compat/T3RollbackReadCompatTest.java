package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-051 — retour arrière de T3 : des étiquettes, des champs à options non ASCII, une valeur
 * de chaque type (dont une orpheline, un flottant exponentiel, un texte de 2 000 points de code
 * avec emoji), une checklist et leurs entrées d'historique sont écrits par board-service ; Symfony
 * les relit à l'identique (tableau, fiche, historique, filtres {@code cf[…]} et {@code q}), puis
 * les modifie ; board-service relit ces écritures à l'identique. Positions de checklist issues de
 * E25 (board-service) puis complétées par Symfony (comptage) : ordre {@code position, id} stable.
 * Dans {@code customValues}, nombres comparés par valeur (B-ADR-15 point 13).
 *
 * <p>Joué avec {@code -Dcompat.t3.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class T3RollbackReadCompatTest {
  private static final String LONG_TEXT = "😀".repeat(10) + "x".repeat(1990);

  static Account alice;
  static Account bob;
  static int board;
  static int list;
  static int card;
  static int label;
  static int select;
  static int text;
  static int number;
  static int date;
  static int check;
  static int url;

  private static Response onBoard(String method, String path, String body) {
    Response r = send(BOARD, alice, method, path, body);
    assertThat(r.statusCode())
        .as("%s %s sur board-service : %s", method, path, r.asString())
        .isLessThan(300);
    return r;
  }

  private static int id(Response r) {
    return json(r).get("id").asInt();
  }

  @BeforeAll
  static void writtenByBoardService() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Retour T3");
    bob = CompatStack.register("Bob Retour T3");
    board = T2Compat.createBoard(SYMFONY, alice, "Retour arrière T3");
    T2Compat.addMember(alice, board, bob);
    list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Carte retour T3").get("id").asInt();
    String b = "/api/boards/" + board;
    label =
        id(onBoard("POST", b + "/labels", "{\"name\":\"Étiquette é/😀\",\"color\":\"#22c55e\"}"));
    onBoard("PATCH", "/api/cards/" + card, "{\"labelIds\":[" + label + "]}");
    select =
        id(
            onBoard(
                "POST",
                b + "/custom-fields",
                "{\"name\":\"Région é\",\"type\":\"select\",\"options\":[{\"id\":\"rég\",\"label\":\"Île-de-France\"},"
                    + "{\"id\":\"漢\",\"label\":\"漢字\"},{\"id\":\"retirée\",\"label\":\"Retirée\"}]}"));
    text = id(onBoard("POST", b + "/custom-fields", "{\"name\":\"Notes / é\"}"));
    number = id(onBoard("POST", b + "/custom-fields", "{\"name\":\"Nombre\",\"type\":\"number\"}"));
    date = id(onBoard("POST", b + "/custom-fields", "{\"name\":\"Date\",\"type\":\"date\"}"));
    check = id(onBoard("POST", b + "/custom-fields", "{\"name\":\"Fait\",\"type\":\"checkbox\"}"));
    url = id(onBoard("POST", b + "/custom-fields", "{\"name\":\"Lien\",\"type\":\"url\"}"));
    String v = "/api/cards/" + card + "/custom-fields/";
    onBoard("PUT", v + select, "{\"value\":\"retirée\"}");
    onBoard(
        "PATCH",
        "/api/custom-fields/" + select,
        "{\"options\":[{\"id\":\"rég\",\"label\":\"Île-de-France\"},{\"id\":\"漢\",\"label\":\"漢字\"}]}");
    onBoard("PUT", v + text, T3Compat.body("value", LONG_TEXT));
    onBoard("PUT", v + number, "{\"value\":\"1e20\"}");
    onBoard("PUT", v + date, "{\"value\":\"2026-12-01T23:30:00-05:00\"}");
    onBoard("PUT", v + check, "{\"value\":true}");
    onBoard("PUT", v + url, "{\"value\":\"https://exemple.fr/a?b=e\"}");
    String add = "/api/cards/" + card + "/checklist";
    onBoard("POST", add, "{\"content\":\"Un é\"}");
    int two = id(onBoard("POST", add, "{\"content\":\"Deux /\"}"));
    onBoard("POST", add, "{\"content\":\"Trois 😀\"}");
    onBoard("PATCH", "/api/checklist/" + two, "{\"done\":true}");
    onBoard("DELETE", "/api/checklist/" + two, null);
    onBoard("POST", add, "{\"content\":\"Quatre (position 3, E25)\"}");
  }

  @Test
  @Order(1)
  @DisplayName(
      "SC-CARD-051 — écritures de board-service relues par Symfony à l'identique : tableau,"
          + " fiche, historique (owner et member)")
  void symfonyReadsBoardServiceWrites() {
    for (Account who : new Account[] {alice, bob}) {
      T3Compat.assertSame(who, "GET", "/api/boards/" + board, null);
      T3Compat.assertSame(who, "GET", "/api/cards/" + card, null);
      T3Compat.assertSame(who, "GET", "/api/cards/" + card + "/activity", null);
      T3Compat.assertSame(who, "GET", "/api/lists/" + list + "/cards", null);
    }
    JsonNode detail = T2Compat.getCard(SYMFONY, alice, card);
    assertThat(detail.get("customValues").get(String.valueOf(select)).asString())
        .as("valeur orpheline relue par Symfony")
        .isEqualTo("retirée");
    assertThat(detail.get("customValues").get(String.valueOf(text)).asString())
        .isEqualTo(LONG_TEXT);
    assertThat(detail.get("customValues").get(String.valueOf(number)).decimalValue())
        .isEqualByComparingTo("1e20");
  }

  @Test
  @Order(2)
  @DisplayName(
      "SC-CARD-051 — filtres cf[…] et q : mêmes cartes trouvées par les deux amonts sur les"
          + " valeurs écrites par board-service")
  void filtersFindTheSameCards() {
    String base = "/api/lists/" + list + "/cards?";
    for (String q :
        List.of(
            "cf%5B" + select + "%5D=retir%C3%A9e",
            "cf%5B" + check + "%5D=true",
            "cf%5B" + date + "%5D=2026-12-01",
            "q=1.0e%2B20",
            "q=xxxxxxxxxx",
            "q=%C3%89tiquette")) {
      T3Compat.assertSame(alice, "GET", base + q, null);
      assertThat(json(send(SYMFONY, alice, "GET", base + q, null)).get("items"))
          .as("?%s trouve la carte", q)
          .isNotEmpty();
    }
    // q ne cherche ni dans la checklist ni dans les libellés d'option : titre, description,
    // étiquettes, membres assignés, numéro et texte stocké des valeurs seulement
    // (backend/src/Repository/CardRepository.php:201-210).
    for (String upstream : new String[] {SYMFONY, BOARD}) {
      assertThat(json(send(upstream, alice, "GET", base + "q=Quatre", null)).get("items"))
          .as(
              "?q=Quatre (élément de checklist présent, absent de tout autre champ de la carte)"
                  + " ne trouve rien sur %s",
              upstream)
          .isEmpty();
    }
  }

  @Test
  @Order(3)
  @DisplayName(
      "SC-CARD-051 — Symfony modifie ensuite (valeur, étiquette, options, checklist par comptage)"
          + " ; board-service relit à l'identique ; ordre (position, id) stable")
  void symfonyThenBoardServiceReads() {
    String v = "/api/cards/" + card + "/custom-fields/";
    for (String[] w :
        List.of(
            new String[] {"PUT", v + number, "{\"value\":\"12.50\"}"},
            new String[] {"PUT", v + select, "{\"value\":\"漢\"}"},
            new String[] {"PUT", v + text, "{\"value\":null}"},
            new String[] {"PATCH", "/api/labels/" + label, "{\"name\":\"Renommée par Symfony\"}"},
            new String[] {
              "PATCH",
              "/api/custom-fields/" + select,
              "{\"options\":[{\"id\":\"漢\",\"label\":\"漢字 modifié\"}]}"
            },
            new String[] {
              "POST", "/api/cards/" + card + "/checklist", "{\"content\":\"Cinq (Symfony)\"}"
            })) {
      Response r = send(SYMFONY, alice, w[0], w[1], w[2]);
      assertThat(r.statusCode())
          .as("%s %s sur Symfony : %s", w[0], w[1], r.asString())
          .isLessThan(300);
    }
    T3Compat.assertSame(alice, "GET", "/api/boards/" + board, null);
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card, null);
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity", null);
    List<String> first = order(BOARD);
    assertThat(order(BOARD)).as("ordre identique d'un appel à l'autre").isEqualTo(first);
    assertThat(order(SYMFONY)).isEqualTo(first);
  }

  @Test
  @Order(4)
  @DisplayName(
      "SC-CARD-051 — board-service modifie encore les données touchées par Symfony ; Symfony"
          + " relit à l'identique")
  void boardServiceWritesAgain() {
    onBoard("PUT", "/api/cards/" + card + "/custom-fields/" + number, "{\"value\":\"1e3\"}");
    onBoard("PATCH", "/api/labels/" + label, "{\"color\":\"#000000\"}");
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card, null);
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity", null);
    T3Compat.assertSame(alice, "GET", "/api/boards/" + board, null);
  }

  private static List<String> order(String base) {
    List<String> out = new ArrayList<>();
    T2Compat.getCard(base, alice, card)
        .get("checklist")
        .forEach(i -> out.add(i.get("position").asInt() + ":" + i.get("id").asInt()));
    return out;
  }
}
