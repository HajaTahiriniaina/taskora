package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-CARD-040 — filtres : parité exacte avec Symfony. Pour chaque combinaison de SC-CARD-023 à 025
 * (mot-clé avec {@code %}, {@code _}, {@code #12}, e-mail d'assigné, valeur JSON, accents ; mine,
 * noMember, members ; noLabel, labels ; status ; champs personnalisés ; pagination), {@code GET
 * /api/lists/{id}/cards} et {@code GET /api/boards/{id}/cards} rendent sur les deux amonts les
 * mêmes cartes, dans le même ordre, avec les mêmes {@code total} et {@code hasMore}.
 *
 * <p>Exclusions voulues :
 *
 * <ul>
 *   <li>E31 : les filtres {@code due=overdue|day|week|month} (maintenant et échéances en UTC chez
 *       board-service) et la valeur de {@code dueDate} des cartes (ordre de travail §1.4) ; {@code
 *       due=none} est comparé.
 * </ul>
 *
 * Les paramètres mal formés (tableaux, entiers et booléens invalides, {@code cf} scalaire) ne sont
 * plus une exclusion : Symfony répond 400 avec le message de {@code InputBag}, board-service le
 * reproduit (revue T2 B2) ; {@code mine=abc} figure dans les combinaisons ci-dessous et les autres
 * cas sont dans {@link QueryParametersCompatTest}.
 *
 * <p>Joué avec {@code -Dcompat.t2.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class CardFilterCompatTest {
  static Account alice;
  static Account bob;
  static Account carla;
  static Account outsider;
  static int board;
  static int list1;
  static int list2;
  static int otherBoardList;
  static int fieldSelect;
  static int fieldCheckbox;
  static int fieldText;
  static int labelUrgent;
  static int labelBug;
  static int labelPayment;
  static int archivedCard;
  static int trashedCard;
  static List<String> filters;

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Filtres");
    bob = CompatStack.register("Bob Filtres");
    carla = CompatStack.register("Carla Filtres");
    outsider = CompatStack.register("Olivier Filtres");
    board = T2Compat.createBoard(SYMFONY, alice, "Filtres");
    T2Compat.addMember(alice, board, bob);
    T2Compat.addMember(alice, board, carla);
    List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board));
    list1 = lists.getFirst();
    list2 = lists.get(1);
    int other = T2Compat.createBoard(SYMFONY, alice, "Autre tableau d'Alice");
    otherBoardList = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, other)).getFirst();
    T2Compat.createCard(SYMFONY, alice, otherBoardList, "Carte d'un autre tableau");

    labelPayment = label("paiement", "#f97316");
    labelUrgent = label("Urgent filtres", "#ef4444");
    labelBug = label("Bug filtres", "#6366f1");
    fieldText = field("{\"name\":\"Note\",\"type\":\"text\"}");
    fieldSelect =
        field(
            "{\"name\":\"Client\",\"type\":\"select\",\"options\":[{\"id\":\"acme\",\"label\":\"ACME\"},{\"id\":\"globex\",\"label\":\"Globex\"},{\"id\":\"opt_é\",\"label\":\"Société é\"}]}");
    fieldCheckbox = field("{\"name\":\"Bloquant\",\"type\":\"checkbox\"}");

    // Cartes numérotées 1 à 24 dans l'ordre de création (la carte n° 12 existe).
    String[] titles = {
      "Paiement facture", // 1
      "Étiquette paiement", // 2
      "Assignée à Bob", // 3
      "Valeur de champ", // 4
      "Acme bloquant", // 5
      "Globex bloquant achevée", // 6
      "Accent option", // 7
      "Remise 50% sur facture", // 8
      "Remise 50 sur facture", // 9
      "Code a_b", // 10
      "Code axb", // 11
      "Carte douze", // 12
      "Lot 12 éléments", // 13
      "Éléphant à l'école", // 14
      "Café du matin", // 15
      "Cafe du soir", // 16
      "Sans rien", // 17
      "En retard", // 18
      "Achevée sans échéance", // 19
      "Dernière de la liste", // 20
      "À archiver", // 21
      "À mettre à la corbeille" // 22
    };
    int[] ids = new int[titles.length + 1];
    for (int i = 0; i < titles.length; i++) {
      ids[i + 1] = T2Compat.createCard(SYMFONY, alice, list1, titles[i]).get("id").asInt();
    }
    for (int i = 1; i <= 3; i++) {
      T2Compat.createCard(SYMFONY, alice, list2, "Seconde liste " + i);
    }
    T2Compat.patchCard(SYMFONY, alice, ids[2], "{\"labelIds\":[" + labelPayment + "]}");
    assign(ids[3], bob);
    setValue(ids[4], fieldText, "\"paiement-v2\"");
    T2Compat.patchCard(
        SYMFONY, alice, ids[5], "{\"labelIds\":[" + labelUrgent + "," + labelBug + "]}");
    assign(ids[5], alice);
    setValue(ids[5], fieldSelect, "\"acme\"");
    setValue(ids[5], fieldCheckbox, "true");
    T2Compat.patchCard(
        SYMFONY, alice, ids[6], "{\"completed\":true,\"labelIds\":[" + labelBug + "]}");
    setValue(ids[6], fieldSelect, "\"globex\"");
    setValue(ids[6], fieldCheckbox, "true");
    assign(ids[7], carla);
    setValue(ids[7], fieldSelect, "\"opt_é\"");
    setValue(ids[7], fieldCheckbox, "true");
    assign(ids[13], bob);
    assign(ids[13], carla);
    T2Compat.patchCard(SYMFONY, alice, ids[18], "{\"dueDate\":\"2020-01-01T00:00:00.000Z\"}");
    T2Compat.patchCard(SYMFONY, alice, ids[19], "{\"completed\":true}");
    archivedCard = ids[21];
    trashedCard = ids[22];
    send(SYMFONY, alice, "POST", "/api/cards/" + archivedCard + "/archive", null);
    send(SYMFONY, alice, "DELETE", "/api/cards/" + trashedCard, null);

    filters = buildFilters();
  }

  private static int label(String name, String color) {
    return json(send(
            SYMFONY,
            alice,
            "POST",
            "/api/boards/" + board + "/labels",
            "{\"name\":\"" + name + "\",\"color\":\"" + color + "\"}"))
        .get("id")
        .asInt();
  }

  private static int field(String body) {
    Response r = send(SYMFONY, alice, "POST", "/api/boards/" + board + "/custom-fields", body);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    return json(r).get("id").asInt();
  }

  private static void setValue(int card, int field, String jsonValue) {
    Response r =
        send(
            SYMFONY,
            alice,
            "PUT",
            "/api/cards/" + card + "/custom-fields/" + field,
            "{\"value\":" + jsonValue + "}");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
  }

  private static void assign(int card, Account who) {
    Response r =
        send(
            SYMFONY,
            alice,
            "POST",
            "/api/cards/" + card + "/assignees",
            "{\"userId\":" + who.id() + "}");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
  }

  /** Chaînes de requête, sans {@code due=overdue|day|week|month} (E31). */
  private static List<String> buildFilters() {
    String emailPart = bob.email().substring(7, 20);
    List<String> f = new ArrayList<>();
    f.add("");
    // SC-CARD-023 — mot-clé
    for (String q :
        new String[] {
          "paiement",
          "PAIEMENT",
          " paiement ",
          "#12",
          "12",
          "#",
          "%",
          "_",
          "50%",
          "a_b",
          "a\\b",
          "\\",
          "elephant",
          "éléphant",
          "ELEPHANT",
          "cafe",
          "café",
          "paiement-v2",
          "acme",
          "opt_é",
          "true",
          emailPart,
          "carte",
          "' OR 1=1 --",
          "\"; DROP TABLE card; --",
          "😀",
          "x".repeat(100),
          "p".repeat(300),
          "paiement" + "z".repeat(95)
        }) {
      f.add("q=" + enc(q));
    }
    // SC-CARD-024 — combinaisons
    f.add("mine=1");
    f.add("mine=true");
    f.add("mine=on");
    f.add("mine=yes");
    f.add("mine=YES");
    f.add("mine=0");
    f.add("mine=no");
    f.add("mine=abc");
    f.add("noMember=1");
    f.add("members=" + bob.id());
    f.add("members=" + bob.id() + "," + carla.id());
    f.add("members=0," + bob.id() + ",0");
    f.add("members=1x,abc");
    f.add("mine=1&noMember=1");
    f.add("mine=1&members=" + bob.id());
    f.add("noMember=1&members=" + carla.id());
    f.add("noLabel=1");
    f.add("labels=" + labelUrgent);
    f.add("labels=" + labelUrgent + "," + labelBug);
    f.add("labels=0");
    f.add("noLabel=1&labels=" + labelUrgent);
    f.add("status=open");
    f.add("status=done");
    f.add("status=OPEN");
    f.add("status=autre");
    f.add("due=none");
    f.add("due=autre");
    f.add("mine=1&noMember=1&labels=" + labelUrgent + "&status=open");
    f.add("mine=1&noMember=1&labels=" + labelUrgent + "&status=open&due=none");
    f.add("q=" + enc("paiement") + "&status=open&noLabel=1");
    f.add("q=" + enc("12") + "&members=" + bob.id() + "," + carla.id());
    // SC-CARD-025 — champs personnalisés
    f.add(cf(fieldSelect) + "=acme");
    f.add(cf(fieldSelect) + "=acme,globex");
    f.add(cf(fieldSelect) + "=" + enc("opt_é"));
    f.add(cf(fieldCheckbox) + "=true");
    f.add(cf(fieldCheckbox) + "=false");
    f.add(cf(fieldSelect) + "=acme,globex&" + cf(fieldCheckbox) + "=true");
    f.add(cf(fieldText) + "=" + enc("paiement-v2"));
    f.add("cf%5B0%5D=acme");
    f.add("cf%5Babc%5D=acme");
    f.add(cf(fieldSelect) + "=");
    f.add(cf(fieldSelect) + "=,,acme,,");
    f.add(cf(fieldSelect) + "=" + "x,".repeat(60) + "acme");
    f.add(cf(fieldSelect) + "=acme&mine=1&status=open");
    // Pagination
    f.add("limit=5");
    f.add("limit=5&offset=5");
    f.add("limit=5&offset=15");
    f.add("limit=5&offset=100");
    f.add("limit=0");
    f.add("limit=-1");
    f.add("limit=1000");
    f.add("offset=-3");
    f.add("q=" + enc("paiement") + "&limit=1&offset=1");
    return f;
  }

  /**
   * Clé du paramètre {@code cf[<id>]}, crochets encodés (Tomcat refuse {@code [} et {@code ]}
   * bruts).
   */
  private static String cf(int fieldId) {
    return "cf%5B" + fieldId + "%5D";
  }

  /**
   * Copie de la page (ou des pages par liste) sans la valeur de {@code dueDate} des cartes (E31).
   */
  private static JsonNode page(JsonNode n) {
    JsonNode copy = n.deepCopy();
    stripDueDates(copy);
    return copy;
  }

  private static void stripDueDates(JsonNode n) {
    if (n instanceof ObjectNode o) {
      if (o.has("items")) {
        o.get("items").forEach(c -> ((ObjectNode) c).remove("dueDate"));
      } else {
        o.forEach(CardFilterCompatTest::stripDueDates);
      }
    }
  }

  private static void sameFiltered(Account who, String path) {
    Response s = send(SYMFONY, who, "GET", path, null);
    Response b = send(BOARD, who, "GET", path, null);
    assertThat(b.statusCode())
        .as("GET %s : statut (Symfony : %s)", path, s.asString())
        .isEqualTo(s.statusCode());
    assertThat(page(json(b)))
        .as("GET %s : mêmes cartes, ordre, total, hasMore", path)
        .isEqualTo(page(json(s)));
  }

  private static String query(String filter) {
    return filter.isEmpty() ? "" : "?" + filter;
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — GET /api/lists/{id}/cards : mêmes cartes, même ordre, mêmes total et hasMore sur les deux amonts pour chaque combinaison de SC-CARD-023 à 025 (hors E31 ; mine=abc : même 400 que Symfony)")
  void listEndpointParity() {
    for (String filter : filters) {
      sameFiltered(alice, "/api/lists/" + list1 + "/cards" + query(filter));
    }
    sameFiltered(alice, "/api/lists/" + list2 + "/cards");
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — GET /api/boards/{id}/cards : mêmes pages par liste sur les deux amonts pour chaque combinaison ; ids dupliqués, nuls ou d'un autre tableau ignorés (IDOR)")
  void boardEndpointParity() {
    String lists = "lists=" + list1 + "," + list2;
    for (String filter : filters) {
      sameFiltered(
          alice,
          "/api/boards/" + board + "/cards?" + lists + (filter.isEmpty() ? "" : "&" + filter));
    }
    sameFiltered(alice, "/api/boards/" + board + "/cards");
    sameFiltered(alice, "/api/boards/" + board + "/cards?lists=");
    sameFiltered(
        alice, "/api/boards/" + board + "/cards?lists=" + list2 + "," + list1 + "," + list2);
    sameFiltered(alice, "/api/boards/" + board + "/cards?lists=0," + list1 + ",abc,99999999");
    sameFiltered(
        alice,
        "/api/boards/" + board + "/cards?lists=" + list1 + "," + otherBoardList + "&limit=3");
    JsonNode viaBoard =
        json(
            send(
                BOARD,
                alice,
                "GET",
                "/api/boards/" + board + "/cards?lists=" + otherBoardList,
                null));
    assertThat(viaBoard.size()).as("aucune donnée d'un autre tableau").isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — pagination par 5 : les pages se suivent sans doublon ni trou et sont identiques sur les deux amonts ; cartes archivée et dans la corbeille jamais renvoyées")
  void paginationWalkParity() {
    List<Integer> seenBySymfony = new ArrayList<>();
    List<Integer> seenByBoard = new ArrayList<>();
    for (int offset = 0; offset < 40; offset += 5) {
      String path = "/api/lists/" + list1 + "/cards?limit=5&offset=" + offset;
      sameFiltered(alice, path);
      json(send(SYMFONY, alice, "GET", path, null))
          .get("items")
          .forEach(c -> seenBySymfony.add(c.get("id").asInt()));
      json(send(BOARD, alice, "GET", path, null))
          .get("items")
          .forEach(c -> seenByBoard.add(c.get("id").asInt()));
    }
    assertThat(seenByBoard).isEqualTo(seenBySymfony);
    Set<Integer> distinct = new LinkedHashSet<>(seenByBoard);
    assertThat(distinct).as("aucun doublon entre les pages").hasSameSizeAs(seenByBoard);
    assertThat(seenByBoard).as("20 cartes ouvertes dans la liste").hasSize(20);
    assertThat(seenByBoard).doesNotContain(archivedCard, trashedCard);
  }

  @Test
  @DisplayName(
      "SC-CARD-040 (E1, U8-a) — non-membre, liste inexistante et tableau inexistant : mêmes 404 des deux côtés")
  void nonMemberAndMissing() {
    T2Compat.assertSame(outsider, "GET", "/api/lists/" + list1 + "/cards", null);
    T2Compat.assertSame(outsider, "GET", "/api/boards/" + board + "/cards?lists=" + list1, null);
    T2Compat.assertSame(alice, "GET", "/api/lists/99999999/cards", null);
    T2Compat.assertSame(alice, "GET", "/api/boards/99999999/cards?lists=1", null);
  }
}
