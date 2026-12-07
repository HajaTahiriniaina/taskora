package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-BOARD-023, SC-BOARD-034 — écritures croisées sur les tables partagées : un tableau créé par
 * board-service reçoit une carte créée par Symfony (numéro 1) ; un tableau créé par Symfony
 * apparaît aussitôt, avec ses compteurs, dans l'accueil servi par board-service ; un tableau mis à
 * la corbeille par board-service rend ses listes et cartes (Symfony) 404 pour ses membres.
 */
@Tag("compat")
class CrossWritesCompatTest {
  private static final String ITEM_IN_TRASH = "Cet élément est dans la corbeille.";
  private static final String BOARD_IN_TRASH = "Ce tableau est dans la corbeille.";

  static Account alice;
  static Account bob;

  @BeforeAll
  static void accounts() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Croisée");
    bob = CompatStack.register("Bob Croisé");
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 — tableau créé par board-service, carte créée par Symfony : numéro 1, compteurs à jour des deux côtés")
  void boardServiceThenSymfony() {
    Response created = send(BOARD, alice, "POST", "/api/boards", "{\"title\":\"Croisé\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    int board = json(created).get("id").asInt();
    int list = json(created).get("lists").get(0).get("id").asInt();
    Response card =
        send(SYMFONY, alice, "POST", "/api/lists/" + list + "/cards", "{\"title\":\"Première\"}");
    assertThat(card.statusCode()).as(card.asString()).isEqualTo(201);
    assertThat(json(card).get("number").asInt()).isEqualTo(1);
    JsonNode viaBoard = json(send(BOARD, alice, "GET", "/api/boards/" + board, null));
    assertThat(viaBoard.get("cardCount").asInt()).isEqualTo(1);
    assertThat(json(send(SYMFONY, alice, "GET", "/api/boards/" + board, null))).isEqualTo(viaBoard);
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 — tableau créé par Symfony : visible immédiatement dans GET /api/boards (board-service), sans cache")
  void symfonyThenBoardService() {
    int before = json(send(BOARD, alice, "GET", "/api/boards", null)).size();
    Response created = send(SYMFONY, alice, "POST", "/api/boards", "{\"title\":\"Par Symfony\"}");
    int board = json(created).get("id").asInt();
    JsonNode home = json(send(BOARD, alice, "GET", "/api/boards", null));
    assertThat(home.size()).isEqualTo(before + 1);
    // Recherche par id : avec created_at DESC, id ASC, un tableau créé dans la même seconde par un
    // autre test peut le précéder (l'ordre est couvert par le miroir).
    JsonNode found = null;
    for (JsonNode b : home) {
      if (b.get("id").asInt() == board) {
        found = b;
      }
    }
    assertThat(found).as("tableau %d dans l'accueil", board).isNotNull();
    assertThat(found.get("listCount").asInt()).isEqualTo(4);
  }

  @Test
  @DisplayName(
      "SC-BOARD-034 — corbeille via board-service : routes Symfony des listes, cartes, archives et étiquettes → 404 avec les messages du §5.3 ; restauration → tout réapparaît")
  void transitiveTrash() {
    Response created =
        send(BOARD, alice, "POST", "/api/boards", "{\"title\":\"Corbeille croisée\"}");
    int board = json(created).get("id").asInt();
    int list = json(created).get("lists").get(0).get("id").asInt();
    send(
        BOARD,
        alice,
        "POST",
        "/api/boards/" + board + "/members",
        "{\"email\":\"" + bob.email() + "\"}");
    int card =
        json(send(SYMFONY, bob, "POST", "/api/lists/" + list + "/cards", "{\"title\":\"x\"}"))
            .get("id")
            .asInt();
    int label =
        json(send(BOARD, alice, "GET", "/api/boards/" + board, null))
            .get("labels")
            .get(0)
            .get("id")
            .asInt();
    assertThat(send(BOARD, alice, "DELETE", "/api/boards/" + board, null).statusCode())
        .isEqualTo(204);
    // §5.3 : ressources enfants (listes, cartes) → « Cet élément… » ; routes du tableau → « Ce
    // tableau… ».
    Map<String, String> expected = new LinkedHashMap<>();
    expected.put("GET /api/lists/" + list + "/cards", ITEM_IN_TRASH);
    expected.put("GET /api/cards/" + card, ITEM_IN_TRASH);
    expected.put("GET /api/boards/" + board + "/archived", BOARD_IN_TRASH);
    // B2 : étiquette du tableau.
    expected.put("PATCH /api/labels/" + label, BOARD_IN_TRASH);
    for (Map.Entry<String, String> e : expected.entrySet()) {
      String[] route = e.getKey().split(" ", 2);
      String body = "PATCH".equals(route[0]) ? "{\"name\":\"x\",\"color\":\"#000000\"}" : null;
      Response r = send(SYMFONY, bob, route[0], route[1], body);
      assertThat(r.statusCode()).as(e.getKey()).isEqualTo(404);
      assertThat(json(r).get("error").asString()).as(e.getKey()).isEqualTo(e.getValue());
    }
    assertThat(
            send(BOARD, alice, "POST", "/api/trash/boards/" + board + "/restore", null)
                .statusCode())
        .isEqualTo(200);
    assertThat(send(SYMFONY, bob, "GET", "/api/cards/" + card, null).statusCode()).isEqualTo(200);
  }

  // ====================================================================== T2 (lot D)

  @Test
  @EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-023 (T2) — carte créée par board-service (numéro 1), pièce jointe ajoutée par Symfony : compteurs et historique visibles des deux côtés, numéros suivants partagés, verify avant et après : V3, V4, V5, V7 sans hausse (V1 non comparé : Symfony ne verrouille pas)")
  void cardByBoardServiceThenAttachmentBySymfony() {
    Response created = send(BOARD, alice, "POST", "/api/boards", "{\"title\":\"Croisé T2\"}");
    assertThat(created.statusCode()).isEqualTo(201);
    int board = json(created).get("id").asInt();
    int list = json(created).get("lists").get(0).get("id").asInt();
    T2Compat.assertInvariants(BOARD, alice, board); // avant
    Map<String, Long> verifyBefore = T2Compat.verifyCounters();

    JsonNode card =
        T2Compat.createCardOnBoardService(alice, board, list, "Créée par board-service");
    assertThat(card.get("number").asInt()).isEqualTo(1);
    int cardId = card.get("id").asInt();
    assertThat(card.get("attachmentCount").asInt()).isZero();

    JsonNode attachment =
        T2Compat.attach(
            alice, cardId, "ajout-symfony.png", "image/png", T2Compat.PNG); // écrit par Symfony

    // Compteurs et fiche : mêmes valeurs des deux côtés, sans donnée périmée.
    JsonNode viaBoard = T2Compat.getCard(BOARD, alice, cardId);
    assertThat(viaBoard.get("attachmentCount").asInt()).isEqualTo(1);
    assertThat(viaBoard.get("attachments").get(0).get("id").asInt())
        .isEqualTo(attachment.get("id").asInt());
    assertThat(T2Compat.getCard(SYMFONY, alice, cardId)).isEqualTo(viaBoard);
    JsonNode page = json(send(BOARD, alice, "GET", "/api/lists/" + list + "/cards", null));
    assertThat(page.get("items").get(0).get("attachmentCount").asInt()).isEqualTo(1);
    assertThat(json(send(SYMFONY, alice, "GET", "/api/lists/" + list + "/cards", null)))
        .isEqualTo(page);
    assertThat(send(BOARD, alice, "GET", "/api/boards/" + board, null).statusCode()).isEqualTo(200);
    assertThat(
            json(send(BOARD, alice, "GET", "/api/boards/" + board, null)).get("cardCount").asInt())
        .isEqualTo(1);

    // Historique : `created` (board-service) puis `attachment` (Symfony), identique des deux côtés.
    JsonNode history = json(send(BOARD, alice, "GET", "/api/cards/" + cardId + "/activity", null));
    assertThat(history)
        .isEqualTo(json(send(SYMFONY, alice, "GET", "/api/cards/" + cardId + "/activity", null)));
    List<String> types = new ArrayList<>();
    history.get("items").forEach(i -> types.add(i.get("type").asString()));
    assertThat(types).containsExactlyInAnyOrder("created", "attachment");

    // Numérotation partagée : Symfony (2) puis board-service (3), sans collision.
    assertThat(T2Compat.createCard(SYMFONY, alice, list, "Deuxième").get("number").asInt())
        .isEqualTo(2);
    assertThat(
            T2Compat.createCardOnBoardService(alice, board, list, "Troisième")
                .get("number")
                .asInt())
        .isEqualTo(3);
    T2Compat.assertInvariants(BOARD, alice, board); // après
    T2Compat.assertInvariants(SYMFONY, alice, board);
    Map<String, Long> verifyAfter = T2Compat.verifyCounters();
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(verifyBefore, verifyAfter);
    // Après une création par board-service, card_seq = plus grand numéro : pas de retard au-dessus
    // de la ligne de base prise avant toute écriture du test (B-ADR-14 point 15).
    T2Compat.assertCardSeqRepaired(verifyBefore, verifyBefore, verifyAfter);
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-023 (T2) — tableau importé par Symfony : compteurs à jour dans l'accueil de board-service, cartes éditables, déplaçables, archivables et numérotées à la suite par board-service, verify avant et après : V3, V4, V5, V7 sans hausse (V1 non comparé : Symfony ne verrouille pas)")
  void importedBoardIsEditableByBoardService() {
    int board =
        T2Compat.importTrello(
            alice, T2Compat.trelloExport("Importé croisé T2", 248, "Trello Externe"));
    T2Compat.assertInvariants(BOARD, alice, board); // avant
    Map<String, Long> verifyBefore = T2Compat.verifyCounters();

    JsonNode home = json(send(BOARD, alice, "GET", "/api/boards", null));
    JsonNode found = null;
    for (JsonNode b : home) {
      if (b.get("id").asInt() == board) {
        found = b;
      }
    }
    assertThat(found).as("tableau importé dans l'accueil").isNotNull();
    assertThat(found.get("cardCount").asInt()).isEqualTo(2);

    int list = T2Compat.listIds(T2Compat.getBoard(BOARD, alice, board)).getFirst();
    JsonNode cards = json(send(BOARD, alice, "GET", "/api/lists/" + list + "/cards", null));
    assertThat(cards.get("total").asInt()).isEqualTo(2);
    int first = cards.get("items").get(0).get("id").asInt();
    int second = cards.get("items").get(1).get("id").asInt();
    assertThat(cards.get("items").get(0).get("number").asInt()).isEqualTo(248);
    assertThat(cards.get("items").get(1).get("number").asInt()).isEqualTo(249);

    // Édition par board-service
    JsonNode edited =
        T2Compat.patchCard(
            BOARD, alice, first, "{\"title\":\"Éditée par board-service\",\"priority\":\"high\"}");
    assertThat(edited.get("title").asString()).isEqualTo("Éditée par board-service");
    assertThat(
            send(
                    BOARD,
                    alice,
                    "POST",
                    "/api/cards/" + first + "/move",
                    "{\"listId\":" + list + ",\"position\":1}")
                .statusCode())
        .isEqualTo(200);
    assertThat(send(BOARD, alice, "POST", "/api/cards/" + second + "/archive", null).statusCode())
        .isEqualTo(200);
    assertThat(send(BOARD, alice, "POST", "/api/cards/" + second + "/restore", null).statusCode())
        .isEqualTo(200);
    JsonNode created = T2Compat.createCardOnBoardService(alice, board, list, "Après l'import");
    assertThat(created.get("number").asInt()).isEqualTo(250);

    // Symfony lit et modifie à son tour ce que board-service a écrit.
    assertThat(T2Compat.getCard(SYMFONY, alice, first).get("title").asString())
        .isEqualTo("Éditée par board-service");
    assertThat(json(send(SYMFONY, alice, "GET", "/api/lists/" + list + "/cards", null)))
        .isEqualTo(json(send(BOARD, alice, "GET", "/api/lists/" + list + "/cards", null)));
    assertThat(T2Compat.createCard(SYMFONY, alice, list, "Par Symfony").get("number").asInt())
        .isEqualTo(251);
    JsonNode history = json(send(BOARD, alice, "GET", "/api/cards/" + first + "/activity", null));
    boolean external = false;
    for (JsonNode item : history.get("items")) {
      external |=
          item.get("actor").has("external") && item.get("actor").get("external").asBoolean();
    }
    assertThat(external).as("l'entrée de l'acteur externe de l'import reste lisible").isTrue();
    T2Compat.assertInvariants(BOARD, alice, board); // après
    T2Compat.assertInvariants(SYMFONY, alice, board);
    Map<String, Long> verifyAfter = T2Compat.verifyCounters();
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(verifyBefore, verifyAfter);
    // Après une création par board-service, card_seq = plus grand numéro : pas de retard au-dessus
    // de la ligne de base prise avant toute écriture du test (B-ADR-14 point 15).
    T2Compat.assertCardSeqRepaired(verifyBefore, verifyBefore, verifyAfter);
  }

  // ====================================================================== T3

  private static Response ok(String base, String method, String path, String body) {
    Response r = send(base, alice, method, path, body);
    assertThat(r.statusCode())
        .as("%s %s %s : %s", base, method, path, r.asString())
        .isLessThan(300);
    return r;
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-023 (T3) — champ créé par board-service, valeur posée par Symfony ; champ créé par"
          + " Symfony, valeur posée par board-service : fiches et tableau identiques des deux côtés"
          + " (nombres par valeur), options non ASCII relues, verify sans hausse")
  void t3FieldAndValueAcrossUpstreams() {
    Map<String, Long> verifyBefore = T2Compat.verifyCounters();
    int board = T2Compat.createBoard(SYMFONY, alice, "Croisé T3");
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    int card = T2Compat.createCard(SYMFONY, alice, list, "Carte croisée T3").get("id").asInt();
    int byBoard =
        T3Compat.createField(
                BOARD,
                alice,
                board,
                "{\"name\":\"Région é\",\"type\":\"select\",\"options\":[{\"id\":\"rég\",\"label\":\"Île / 漢\"}]}")
            .get("id")
            .asInt();
    int bySymfony =
        T3Compat.createField(SYMFONY, alice, board, "{\"name\":\"Nombre\",\"type\":\"number\"}")
            .get("id")
            .asInt();
    ok(SYMFONY, "PUT", "/api/cards/" + card + "/custom-fields/" + byBoard, "{\"value\":\"rég\"}");
    ok(BOARD, "PUT", "/api/cards/" + card + "/custom-fields/" + bySymfony, "{\"value\":\"1e3\"}");
    JsonNode detail = T2Compat.getCard(BOARD, alice, card).get("customValues");
    assertThat(detail.get(String.valueOf(byBoard)).asString()).isEqualTo("rég");
    assertThat(detail.get(String.valueOf(bySymfony)).decimalValue()).isEqualByComparingTo("1000");
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card, null);
    T3Compat.assertSame(alice, "GET", "/api/boards/" + board, null);
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity", null);
    // Chacun relit puis modifie la valeur posée par l'autre.
    ok(BOARD, "PUT", "/api/cards/" + card + "/custom-fields/" + byBoard, "{\"value\":null}");
    ok(
        SYMFONY,
        "PUT",
        "/api/cards/" + card + "/custom-fields/" + bySymfony,
        "{\"value\":\"12.50\"}");
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card, null);
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity", null);
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(verifyBefore, T2Compat.verifyCounters());
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-023 (T3) — tableau importé de Trello par Symfony (étiquettes, checklist) :"
          + " étiquettes renommées, créées, supprimées, champ créé, valeur posée, checklist complétée"
          + " et cochée par board-service ; Symfony relit à l'identique ; verify avant et après sans"
          + " hausse")
  void t3ImportedBoardEditedByBoardService() {
    String export =
        "{\"name\":\"Importé T3 "
            + System.nanoTime()
            + "\",\"labels\":[{\"id\":\"lab1\",\"name\":\"Importée é\",\"color\":\"green\"},"
            + "{\"id\":\"lab2\",\"name\":\"Bug\",\"color\":\"red\"}],"
            + "\"lists\":[{\"id\":\"l1\",\"name\":\"À faire\",\"pos\":1}],"
            + "\"cards\":[{\"id\":\"c1\",\"idList\":\"l1\",\"name\":\"Importée T3\",\"idShort\":5,"
            + "\"pos\":1,\"idLabels\":[\"lab1\",\"lab2\"]}],"
            + "\"checklists\":[{\"id\":\"cl1\",\"idCard\":\"c1\",\"checkItems\":["
            + "{\"id\":\"i1\",\"name\":\"Un\",\"state\":\"complete\",\"pos\":1},"
            + "{\"id\":\"i2\",\"name\":\"Deux\",\"state\":\"incomplete\",\"pos\":2}]}],"
            + "\"actions\":[]}";
    int board = T2Compat.importTrello(alice, export);
    T2Compat.assertInvariants(BOARD, alice, board); // avant
    Map<String, Long> verifyBefore = T2Compat.verifyCounters();
    JsonNode b = T2Compat.getBoard(BOARD, alice, board);
    Map<String, Integer> labels = new LinkedHashMap<>();
    b.get("labels").forEach(l -> labels.put(l.get("name").asString(), l.get("id").asInt()));
    assertThat(labels).containsOnlyKeys("Importée é", "Bug");
    int list = T2Compat.listIds(b).getFirst();
    int card =
        json(send(BOARD, alice, "GET", "/api/lists/" + list + "/cards", null))
            .get("items")
            .get(0)
            .get("id")
            .asInt();
    JsonNode imported = T2Compat.getCard(BOARD, alice, card);
    List<Integer> items = new ArrayList<>();
    imported.get("checklist").forEach(i -> items.add(i.get("id").asInt()));
    assertThat(items).hasSize(2);

    ok(
        BOARD,
        "PATCH",
        "/api/labels/" + labels.get("Importée é"),
        "{\"name\":\"Renommée é\",\"color\":\"#111111\"}");
    ok(BOARD, "DELETE", "/api/labels/" + labels.get("Bug"), null);
    int created =
        json(ok(BOARD, "POST", "/api/boards/" + board + "/labels", "{\"name\":\"Nouvelle\"}"))
            .get("id")
            .asInt();
    ok(
        BOARD,
        "PATCH",
        "/api/cards/" + card,
        "{\"labelIds\":[" + labels.get("Importée é") + "," + created + "]}");
    int field =
        json(ok(
                BOARD,
                "POST",
                "/api/boards/" + board + "/custom-fields",
                "{\"name\":\"Lien\",\"type\":\"url\"}"))
            .get("id")
            .asInt();
    ok(
        BOARD,
        "PUT",
        "/api/cards/" + card + "/custom-fields/" + field,
        "{\"value\":\"https://exemple.fr/a\"}");
    JsonNode added =
        json(ok(BOARD, "POST", "/api/cards/" + card + "/checklist", "{\"content\":\"Trois\"}"));
    assertThat(added.get("position").asInt())
        .as("max + 1 après les positions importées 0, 1")
        .isEqualTo(2);
    ok(BOARD, "PATCH", "/api/checklist/" + items.get(1), "{\"done\":true}");
    ok(
        BOARD,
        "PATCH",
        "/api/checklist/" + items.getFirst(),
        "{\"done\":false,\"content\":\"Un renommé\"}");

    T3Compat.assertSame(alice, "GET", "/api/boards/" + board, null);
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card, null);
    T3Compat.assertSame(alice, "GET", "/api/cards/" + card + "/activity", null);
    T3Compat.assertSame(alice, "GET", "/api/lists/" + list + "/cards", null);
    JsonNode viaSymfony = T2Compat.getCard(SYMFONY, alice, card);
    assertThat(viaSymfony.get("labelIds").size()).isEqualTo(2);
    assertThat(viaSymfony.get("checklistTotal").asInt()).isEqualTo(3);
    assertThat(viaSymfony.get("checklistDone").asInt()).isEqualTo(1);
    T2Compat.assertInvariants(BOARD, alice, board); // après
    T2Compat.assertInvariants(SYMFONY, alice, board);
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(verifyBefore, T2Compat.verifyCounters());
  }
}
