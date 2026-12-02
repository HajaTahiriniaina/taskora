package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotCReads;
import com.taskora.board.support.SymfonyQueryErrors;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Requests.Paths;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-LIST-005, 006, 009 (côté board-service), 014 — pages de cartes d'une liste ({@code GET
 * /lists/{id}/cards}) et chargement groupé ({@code GET /boards/{id}/cards}) : pagination par 30
 * sans doublon ni trou avec les positions en doublon de la grande liste 2204, bornes de {@code
 * offset} et {@code limit}, {@code total} et {@code hasMore}, limite de 20 listes, ordre de {@code
 * lists}, aucune donnée d'un autre tableau (IDOR). Toute réponse est validée contre le contrat par
 * {@link T2Requests}.
 */
class ListCardsPageIT extends T2ApiTestBase {
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String BOARD_NOT_FOUND = "Tableau introuvable.";

  private JsonNode page(String token, int listId, String... query) {
    Response r = t2.listCards(token, listId, params(query));
    assertStatus(r, 200);
    return json(r);
  }

  private JsonNode grouped(String token, int boardId, String... query) {
    Response r = t2.boardCards(token, boardId, params(query));
    assertStatus(r, 200);
    return json(r);
  }

  /** 3 cartes archivées et 2 dans la corbeille dans la grande liste (SC-LIST-005). */
  private static void addArchivedAndTrashedToBigList() {
    for (int i = 0; i < 3; i++) {
      LotCReads.insertCard(
          T2Fixture.BOARD,
          T2Fixture.LIST_BIG,
          4101 + i,
          176 + i,
          "Archivée lot " + i,
          null,
          -1,
          "2026-11-10 08:00:00",
          null,
          null);
    }
    for (int i = 0; i < 2; i++) {
      LotCReads.insertCard(
          T2Fixture.BOARD,
          T2Fixture.LIST_BIG,
          4201 + i,
          179 + i,
          "Supprimée lot " + i,
          null,
          -1,
          null,
          "2026-11-24 09:00:00",
          Fixture.ALICE);
    }
    LotCReads.syncCardSeq(T2Fixture.BOARD);
  }

  /** Liste 2290 du tableau T2 avec 250 cartes ouvertes (bornes de limit au-delà de 200). */
  private static int addListOf250() {
    int list = 2290;
    LotCReads.insertList(T2Fixture.BOARD, list, "Liste de 250", 8, null, null);
    LotCReads.insertOpenCards(T2Fixture.BOARD, list, 5001, 300, 0, 250, "Lot ");
    LotCReads.syncCardSeq(T2Fixture.BOARD);
    return list;
  }

  /** 25 listes ouvertes de plus (ids 2301 à 2325, positions 8 à 32). */
  private static List<Integer> addTwentyFiveLists() {
    List<Integer> ids = new ArrayList<>();
    for (int i = 0; i < 25; i++) {
      int id = 2301 + i;
      LotCReads.insertList(T2Fixture.BOARD, id, "Extra " + i, 8 + i, null, null);
      ids.add(id);
    }
    return ids;
  }

  // ------------------------------------------------------------------ SC-LIST-005

  @Test
  @DisplayName(
      "SC-LIST-005 — 75 ouvertes, 3 archivées, 2 en corbeille : pages de 30, 30 et 15 triées par"
          + " position, total 75, hasMore true, true, false")
  void pagesOf30() {
    addArchivedAndTrashedToBigList();
    List<Integer> order = T2Fixture.bigListOrder();

    JsonNode first = page(owner(), T2Fixture.LIST_BIG, "offset", "0");
    JsonNode second = page(owner(), T2Fixture.LIST_BIG, "offset", "30");
    JsonNode third = page(owner(), T2Fixture.LIST_BIG, "offset", "60");

    assertThat(LotCReads.itemIds(first)).containsExactlyElementsOf(order.subList(0, 30));
    assertThat(LotCReads.itemIds(second)).containsExactlyElementsOf(order.subList(30, 60));
    assertThat(LotCReads.itemIds(third)).containsExactlyElementsOf(order.subList(60, 75));
    for (JsonNode p : List.of(first, second, third)) {
      assertThat(p.get("total").asInt()).as("total = cartes ouvertes seulement").isEqualTo(75);
    }
    assertThat(first.get("hasMore").asBoolean()).isTrue();
    assertThat(second.get("hasMore").asBoolean()).isTrue();
    assertThat(third.get("hasMore").asBoolean()).isFalse();
    assertThat(first.get("offset").asInt()).isZero();
    assertThat(second.get("offset").asInt()).isEqualTo(30);
    assertThat(third.get("offset").asInt()).isEqualTo(60);
  }

  @Test
  @DisplayName("SC-LIST-005 — sans paramètre : offset 0 et limit 30 par défaut")
  void defaults() {
    JsonNode p = page(owner(), T2Fixture.LIST_BIG);
    assertThat(p.get("items")).hasSize(30);
    assertThat(p.get("offset").asInt()).isZero();
    assertThat(p.get("total").asInt()).isEqualTo(75);
    assertThat(p.get("hasMore").asBoolean()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — limit=500 devient 200, limit=0 ou négatif devient 1 (liste de 250 cartes)")
  void limitBounds() {
    int list = addListOf250();
    assertThat(page(owner(), list, "limit", "500").get("items")).hasSize(200);
    assertThat(page(owner(), list, "limit", "201").get("items")).hasSize(200);
    assertThat(page(owner(), list, "limit", "200").get("items")).hasSize(200);
    assertThat(page(owner(), list, "limit", "199").get("items")).hasSize(199);
    assertThat(page(owner(), list, "limit", "1").get("items")).hasSize(1);
    assertThat(page(owner(), list, "limit", "0").get("items")).hasSize(1);
    assertThat(page(owner(), list, "limit", "-3").get("items")).hasSize(1);
    JsonNode clamped = page(owner(), list, "limit", "500");
    assertThat(clamped.get("total").asInt()).isEqualTo(250);
    assertThat(clamped.get("hasMore").asBoolean()).isTrue();
    assertThat(page(owner(), list, "limit", "0").get("hasMore").asBoolean()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — offset négatif devient 0 ; offset au-delà du total : items vides, hasMore false")
  void offsetBounds() {
    int list = addListOf250();
    JsonNode negative = page(owner(), list, "offset", "-10", "limit", "5");
    assertThat(negative.get("offset").asInt()).isZero();
    assertThat(LotCReads.itemIds(negative))
        .containsExactlyElementsOf(T2Sql.openCardIds(list).subList(0, 5));

    JsonNode atEnd = page(owner(), list, "offset", "250");
    assertThat(atEnd.get("items")).isEmpty();
    assertThat(atEnd.get("hasMore").asBoolean()).isFalse();
    assertThat(atEnd.get("total").asInt()).isEqualTo(250);
    assertThat(atEnd.get("offset").asInt()).isEqualTo(250);

    JsonNode far = page(owner(), list, "offset", "100000");
    assertThat(far.get("items")).isEmpty();
    assertThat(far.get("hasMore").asBoolean()).isFalse();
    assertThat(far.get("total").asInt()).isEqualTo(250);

    JsonNode last = page(owner(), list, "offset", "249", "limit", "5");
    assertThat(last.get("items")).hasSize(1);
    assertThat(last.get("hasMore").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("SC-LIST-005 — offset gigantesque (hors entier 32 bits) : jamais de 5xx, page vide")
  void hugeOffset() {
    Response r = t2.listCards(owner(), T2Fixture.LIST_BIG, params("offset", "99999999999"));
    assertThat(r.statusCode()).as("corps = %s", r.asString()).isIn(200, 400);
    if (r.statusCode() == 200) {
      assertThat(json(r).get("items")).isEmpty();
      assertThat(json(r).get("hasMore").asBoolean()).isFalse();
    }
  }

  @Test
  @DisplayName("SC-LIST-005 — liste vide : items [], total 0, hasMore false")
  void emptyList() {
    JsonNode p = page(owner(), T2Fixture.LIST_EMPTY);
    assertThat(p.get("items")).isEmpty();
    assertThat(p.get("total").asInt()).isZero();
    assertThat(p.get("hasMore").asBoolean()).isFalse();
    assertThat(p.get("offset").asInt()).isZero();
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — liste 2201 : seules les 5 cartes ouvertes, ni archivées ni en corbeille, par"
          + " position")
  void openCardsOnly() {
    JsonNode p = page(owner(), T2Fixture.LIST_TODO);
    assertThat(LotCReads.itemIds(p)).containsExactlyElementsOf(T2Fixture.TODO_OPEN);
    assertThat(p.get("total").asInt()).isEqualTo(5);
    assertThat(p.get("hasMore").asBoolean()).isFalse();
    for (int i = 0; i < 5; i++) {
      assertThat(p.get("items").get(i).get("position").asInt()).isEqualTo(i);
      assertThat(p.get("items").get(i).get("listId").asInt()).isEqualTo(T2Fixture.LIST_TODO);
    }
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — une liste archivée du tableau reste lisible (cartes ouvertes seulement)")
  void archivedListReadable() {
    JsonNode p = page(owner(), T2Fixture.LIST_ARCHIVED);
    assertThat(LotCReads.itemIds(p)).containsExactly(3310, 3311);
    assertThat(p.get("total").asInt()).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — carte riche : compteurs, couverture (miniature), assigné, étiquette, historique"
          + " de dates ATOM de Paris")
  void richCardFields() {
    JsonNode c = page(owner(), T2Fixture.LIST_TODO).get("items").get(0);
    assertThat(c.get("id").asInt()).isEqualTo(3001);
    assertThat(c.get("number").asInt()).isEqualTo(1);
    assertThat(c.get("title").asString()).isEqualTo("Carte T2-A");
    assertThat(c.get("description").asString())
        .isEqualTo("<p>Description <strong>riche</strong></p>");
    assertThat(c.get("dueDate").isNull()).isTrue();
    assertThat(c.get("completed").asBoolean()).isFalse();
    assertThat(c.get("archivedAt").isNull()).isTrue();
    assertThat(c.get("cover").isNull()).isTrue();
    assertThat(c.get("coverImage").asString()).isEqualTo(T2Fixture.COVER_URL_WITH_THUMB);
    assertThat(c.get("coverAttachmentId").asInt()).isEqualTo(T2Fixture.ATT_IMAGE_WITH_THUMB);
    assertThat(c.get("priority").asString()).isEqualTo("none");
    assertThat(c.get("labelIds"))
        .extracting(JsonNode::asInt)
        .containsExactly(T2Fixture.LABEL_URGENT);
    assertThat(c.get("assignees")).hasSize(1);
    assertThat(c.get("assignees").get(0).get("id").asInt()).isEqualTo(Fixture.CARLA);
    assertThat(c.get("assignees").get(0).get("name").asString()).isEqualTo("Carla Membre");
    assertThat(c.get("assignees").get(0).get("email").asString()).isEqualTo(Fixture.CARLA_EMAIL);
    assertThat(c.get("commentCount").asInt()).isEqualTo(3);
    assertThat(c.get("attachmentCount").asInt()).isEqualTo(4);
    assertThat(c.get("checklistTotal").asInt()).isEqualTo(4);
    assertThat(c.get("checklistDone").asInt()).isEqualTo(2);
    assertThat(c.get("customValues")).isEmpty();
    assertAtom(c.get("createdAt"), "2026-11-20T10:00:00+01:00");
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — carte à couverture colorée : coverImage null, pièce jointe comptée, checklist 0/1")
  void colouredCoverCard() {
    JsonNode c = page(owner(), T2Fixture.LIST_TODO).get("items").get(1);
    assertThat(c.get("id").asInt()).isEqualTo(3002);
    assertThat(c.get("cover").asString()).isEqualTo("#6366f1");
    assertThat(c.get("coverImage").isNull()).isTrue();
    assertThat(c.get("coverAttachmentId").isNull()).isTrue();
    assertThat(c.get("priority").asString()).isEqualTo("low");
    assertThat(c.get("description").asString()).isEqualTo("Markdown **hérité**");
    assertThat(c.get("attachmentCount").asInt()).isEqualTo(1);
    assertThat(c.get("checklistTotal").asInt()).isEqualTo(1);
    assertThat(c.get("checklistDone").asInt()).isZero();
    assertThat(c.get("commentCount").asInt()).isZero();
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — échéance relue en UTC (…+00:00) et valeurs de champ en JSON stocké : 3015, 3012,"
          + " 3013, 3017, 3036, 3037")
  void dueDatesAndCustomValues() {
    JsonNode items = page(owner(), T2Fixture.LIST_FILTERS, "limit", "200").get("items");
    Map<Integer, JsonNode> byId = new java.util.HashMap<>();
    items.forEach(i -> byId.put(i.get("id").asInt(), i));

    JsonNode acme = byId.get(T2Fixture.F_ACME_BLOCKING);
    assertAtom(acme.get("dueDate"), "2026-11-27T18:00:00+00:00");
    assertThat(acme.get("priority").asString()).isEqualTo("high");
    assertThat(acme.get("customValues"))
        .isEqualTo(JSON.readTree("{\"2301\":\"acme\",\"2302\":true}"));
    assertThat(acme.get("labelIds"))
        .extracting(JsonNode::asInt)
        .containsExactly(T2Fixture.LABEL_URGENT, T2Fixture.LABEL_BUG);
    assertThat(acme.get("assignees").get(0).get("id").asInt()).isEqualTo(Fixture.ALICE);

    assertThat(byId.get(T2Fixture.F_NUMBER_12).get("customValues"))
        .isEqualTo(JSON.readTree("{\"2303\":8}"));
    assertThat(byId.get(T2Fixture.F_ASSIGNEE_MARC).get("customValues"))
        .isEqualTo(JSON.readTree("{\"2303\":12.5}"));
    assertThat(byId.get(T2Fixture.F_ACCENT_OPTION).get("customValues"))
        .isEqualTo(JSON.readTree("{\"2301\":\"opt_é\",\"2302\":true}"));
    assertThat(byId.get(T2Fixture.F_GLOBEX_BLOCKING).get("completed").asBoolean()).isTrue();
    assertAtom(byId.get(T2Fixture.F_DUE_WINTER).get("dueDate"), T2Fixture.DUE_WINTER_ATOM);
    assertAtom(byId.get(T2Fixture.F_DUE_SUMMER).get("dueDate"), T2Fixture.DUE_SUMMER_ATOM);
    assertThat(byId.get(T2Fixture.F_TITLE_PAIEMENT).get("dueDate").isNull()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — aucune carte d'un autre tableau dans une page, même avec des filtres larges")
  void noOtherBoardData() {
    String all = page(owner(), T2Fixture.LIST_FILTERS, "limit", "200").toString();
    assertThat(all)
        .doesNotContain("Carte B1")
        .doesNotContain("Étiquette B")
        .doesNotContain("valeur B");
    assertThat(
            page(
                    owner(),
                    T2Fixture.LIST_FILTERS,
                    "labels",
                    String.valueOf(T2Fixture.LABEL_OTHER_BOARD))
                .get("items"))
        .isEmpty();
  }

  // ------------------------------------------------------------------ SC-LIST-005 : paramètres mal
  // formés

  static Stream<Arguments> malformedPagingQueries() {
    // route liste : offset puis limit (ListController) ; route groupée : limit seul (offset ignoré)
    return Stream.of(
        Arguments.of("offset=abc", SymfonyQueryErrors.notInt("offset"), null),
        Arguments.of("offset=1.5", SymfonyQueryErrors.notInt("offset"), null),
        Arguments.of("offset=", SymfonyQueryErrors.notInt("offset"), null),
        Arguments.of("offset=01", SymfonyQueryErrors.notInt("offset"), null),
        Arguments.of("offset=99999999999999999999", SymfonyQueryErrors.notInt("offset"), null),
        Arguments.of("offset%5B%5D=1", SymfonyQueryErrors.arrayGiven("offset"), null),
        Arguments.of(
            "limit=abc", SymfonyQueryErrors.notInt("limit"), SymfonyQueryErrors.notInt("limit")),
        Arguments.of(
            "limit=1.5", SymfonyQueryErrors.notInt("limit"), SymfonyQueryErrors.notInt("limit")),
        Arguments.of(
            "limit=", SymfonyQueryErrors.notInt("limit"), SymfonyQueryErrors.notInt("limit")),
        Arguments.of(
            "limit=1,2", SymfonyQueryErrors.notInt("limit"), SymfonyQueryErrors.notInt("limit")),
        Arguments.of(
            "limit%5B%5D=1",
            SymfonyQueryErrors.arrayGiven("limit"), SymfonyQueryErrors.arrayGiven("limit")));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("malformedPagingQueries")
  @DisplayName(
      "SC-LIST-005 — offset ou limit non entier (ou tableau) : 400 et message exact de Symfony 8.1, jamais 5xx ; la route groupée ignore offset (200)")
  void malformedPaging(String rawQuery, String listMessage, String groupedMessage) {
    Response r = get(owner(), Paths.listCards(T2Fixture.LIST_BIG) + "?" + rawQuery);
    assertError(r, 400, listMessage);
    Response grouped = get(owner(), Paths.boardCards(T2Fixture.BOARD) + "?lists=2201&" + rawQuery);
    if (groupedMessage == null) {
      assertStatus(grouped, 200);
    } else {
      assertError(grouped, 400, groupedMessage);
    }
  }

  @ParameterizedTest(name = "[{index}] limit={0}")
  @ValueSource(strings = {"+1", " 2", "2 ", "-0"})
  @DisplayName(
      "SC-LIST-005 — entiers valides pour FILTER_VALIDATE_INT (signe +, espaces autour, -0) : 200, jamais 400")
  void lenientIntegersAccepted(String limit) {
    String encoded = limit.replace("+", "%2B").replace(" ", "%20");
    assertStatus(get(owner(), Paths.listCards(T2Fixture.LIST_BIG) + "?limit=" + encoded), 200);
    assertStatus(
        get(owner(), Paths.boardCards(T2Fixture.BOARD) + "?lists=2201&limit=" + encoded), 200);
    assertStatus(get(owner(), Paths.listCards(T2Fixture.LIST_BIG) + "?offset=" + encoded), 200);
  }

  @Test
  @DisplayName("SC-LIST-005 — sans jeton : 401 Lexik sur les deux routes de lecture")
  void anonymous() {
    assertStatus(t2.listCards(owner(), T2Fixture.LIST_BIG), 200); // la route existe pour un membre
    assertAuthError(get(null, Paths.listCards(T2Fixture.LIST_BIG)), "JWT Token not found");
    assertAuthError(
        get(null, Paths.boardCards(T2Fixture.BOARD) + "?lists=2201"), "JWT Token not found");
  }

  @Test
  @DisplayName(
      "SC-LIST-005 — non-membre ≡ liste inexistante : même 404 (statut, corps, en-têtes), même avec filtres")
  void nonMemberIndistinguishable() {
    assertStatus(
        t2.listCards(owner(), T2Fixture.LIST_BIG, params("q", "Carte")),
        200); // témoin : un membre lit
    Response foreign = t2.listCards(nonMember(), T2Fixture.LIST_BIG, params("q", "Carte"));
    Response missing = t2.listCards(nonMember(), 99_999_999, params("q", "Carte"));
    assertError(foreign, 404, NOT_FOUND);
    assertIndistinguishable(foreign, missing, "liste d'Alice vue par Nadia");
    // le contrôle d'accès précède l'analyse des paramètres : pas de message de validation pour un
    // étranger
    assertIndistinguishable(
        get(nonMember(), Paths.listCards(T2Fixture.LIST_BIG) + "?offset=abc"),
        get(nonMember(), Paths.listCards(99_999_999) + "?offset=abc"),
        "paramètre invalide vu par un non-membre");
    assertError(
        get(nonMember(), Paths.listCards(T2Fixture.LIST_BIG) + "?offset=abc"), 404, NOT_FOUND);
  }

  // ------------------------------------------------------------------ SC-LIST-014

  /** Parcourt la liste page par page et renvoie les ids dans l'ordre reçu. */
  private List<Integer> walk(int listId, int limit, String... filter) {
    List<Integer> seen = new ArrayList<>();
    int offset = 0;
    boolean more = true;
    int guard = 0;
    while (more) {
      List<String> q =
          new ArrayList<>(
              List.of("offset", String.valueOf(offset), "limit", String.valueOf(limit)));
      q.addAll(List.of(filter));
      JsonNode p = page(owner(), listId, q.toArray(String[]::new));
      List<Integer> ids = LotCReads.itemIds(p);
      assertThat(p.get("total").asInt()).as("total stable entre les pages").isEqualTo(75);
      assertThat(p.get("hasMore").asBoolean())
          .as("hasMore = offset + taille < total (offset %d)", offset)
          .isEqualTo(offset + ids.size() < 75);
      seen.addAll(ids);
      more = p.get("hasMore").asBoolean();
      offset += limit;
      assertThat(++guard).as("pas de boucle infinie").isLessThan(200);
    }
    return seen;
  }

  @ParameterizedTest(name = "[{index}] limit={0}")
  @ValueSource(ints = {30, 7, 1, 74, 75, 200})
  @DisplayName(
      "SC-LIST-014 — 75 cartes dont 10 positions en doublon : l'union des pages est exactement"
          + " l'ensemble des cartes ouvertes, sans doublon ni trou, ordre (position, id)")
  void stablePagination(int limit) {
    List<Integer> seen = walk(T2Fixture.LIST_BIG, limit);
    Set<Integer> distinct = new LinkedHashSet<>(seen);
    assertThat(distinct).as("aucune carte deux fois").hasSameSizeAs(seen);
    assertThat(seen).as("aucune carte manquante").hasSize(75);
    assertThat(seen).containsExactlyElementsOf(T2Fixture.bigListOrder());
  }

  @Test
  @DisplayName(
      "SC-LIST-014 — les filtres actifs ne cassent pas la stabilité (q=Carte lot, status=open)")
  void stablePaginationWithFilters() {
    assertThat(walk(T2Fixture.LIST_BIG, 7, "q", "Carte lot"))
        .containsExactlyElementsOf(T2Fixture.bigListOrder());
    assertThat(walk(T2Fixture.LIST_BIG, 13, "status", "open"))
        .containsExactlyElementsOf(T2Fixture.bigListOrder());
  }

  @Test
  @DisplayName(
      "SC-LIST-014 — positions à égalité : 4001 puis 4066 (position 0), 4002 puis 4067 (position 1)…")
  void tiedPositionsOrderedById() {
    JsonNode six = page(owner(), T2Fixture.LIST_BIG, "limit", "6");
    JsonNode items = six.get("items");
    assertThat(LotCReads.itemIds(six)).containsExactly(4001, 4066, 4002, 4067, 4003, 4068);
    assertThat(items.get(0).get("position").asInt()).isEqualTo(0);
    assertThat(items.get(1).get("position").asInt()).isEqualTo(0);
    assertThat(items.get(2).get("position").asInt()).isEqualTo(1);
    assertThat(items.get(3).get("position").asInt()).isEqualTo(1);
    assertThat(items.get(1).get("number").asInt()).isEqualTo(T2Fixture.bigCardNumber(66));
  }

  // ------------------------------------------------------------------ SC-LIST-006

  @Test
  @DisplayName(
      "SC-LIST-006 — lists=ouverte,ouverte,archivée,étrangère : seules les listes ouvertes du tableau"
          + " (clés « 2201 » et « 2202 »)")
  void groupedKeepsOpenListsOfTheBoard() {
    JsonNode body =
        grouped(
            owner(),
            T2Fixture.BOARD,
            "lists",
            "2201,2202," + T2Fixture.LIST_ARCHIVED + "," + T2Fixture.LIST_B_OPEN,
            "limit",
            "30");
    assertThat(LotCReads.keys(body)).containsExactly("2201", "2202");
    assertThat(LotCReads.itemIds(body.get("2201"))).containsExactlyElementsOf(T2Fixture.TODO_OPEN);
    assertThat(body.get("2202").get("total").asInt()).isEqualTo(28);
    assertThat(body.toString())
        .doesNotContain("Carte B1")
        .doesNotContain("Carte de liste archivée");
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — listes archivée, dans la corbeille et d'un autre tableau : jamais de clé")
  void groupedDropsArchivedTrashedAndForeign() {
    for (int list :
        List.of(
            T2Fixture.LIST_ARCHIVED,
            T2Fixture.LIST_TRASHED,
            T2Fixture.LIST_ARCHIVED_2,
            T2Fixture.LIST_TRASHED_2,
            T2Fixture.LIST_B_OPEN,
            T2Fixture.LIST_B_ARCHIVED,
            T2Fixture.LIST_IMPORT)) {
      JsonNode body = grouped(owner(), T2Fixture.BOARD, "lists", String.valueOf(list));
      assertThat(body).as("lists=%d", list).isEmpty();
      assertThat(body.isObject()).isTrue();
    }
  }

  @Test
  @DisplayName("SC-LIST-006 — ordre des clés = ordre de lists ; doublons fusionnés")
  void groupedOrderAndDuplicates() {
    JsonNode body = grouped(owner(), T2Fixture.BOARD, "lists", "2204,2201,2203,2204,2201");
    assertThat(LotCReads.keys(body)).containsExactly("2204", "2201", "2203");
    assertThat(body.get("2203").get("items")).isEmpty();
    assertThat(body.get("2203").get("total").asInt()).isZero();
    assertThat(body.get("2203").get("hasMore").asBoolean()).isFalse();
    assertThat(body.get("2203").get("offset").asInt()).isZero();
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — lists vide ou absent : {} ; valeurs non numériques ignorées ; zéros de tête retirés")
  void groupedListsParsing() {
    assertThat(grouped(owner(), T2Fixture.BOARD)).isEmpty();
    assertThat(grouped(owner(), T2Fixture.BOARD, "lists", "")).isEmpty();
    assertThat(grouped(owner(), T2Fixture.BOARD, "lists", "0,abc,-1,,x1")).isEmpty();
    assertThat(grouped(owner(), T2Fixture.BOARD, "lists", "99999999999")).isEmpty();
    assertThat(grouped(owner(), T2Fixture.BOARD).isObject()).isTrue();
    assertThat(
            LotCReads.keys(
                grouped(owner(), T2Fixture.BOARD, "lists", "abc,2201,,x1,2202xyz,0,002203")))
        .as("intval : préfixe numérique conservé, zéros retirés")
        .containsExactly("2201", "2202", "2203");
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — au plus 20 listes : les ids étrangers ou archivés ne comptent pas, les suivantes sont ignorées")
  void groupedMaximumTwentyLists() {
    List<Integer> extra = addTwentyFiveLists();
    List<String> wanted = new ArrayList<>(List.of("2211", "2205", "2206"));
    extra.forEach(id -> wanted.add(String.valueOf(id)));
    wanted.add("2201");
    JsonNode body = grouped(owner(), T2Fixture.BOARD, "lists", String.join(",", wanted));
    List<String> expected = extra.subList(0, 20).stream().map(String::valueOf).toList();
    assertThat(LotCReads.keys(body)).containsExactlyElementsOf(expected);
    assertThat(body.has("2201")).isFalse();
    assertThat(body.has("2211")).isFalse();

    JsonNode exactly20 =
        grouped(
            owner(),
            T2Fixture.BOARD,
            "lists",
            String.join(",", extra.subList(0, 20).stream().map(String::valueOf).toList()));
    assertThat(exactly20).hasSize(20);

    JsonNode all =
        grouped(
            owner(),
            T2Fixture.BOARD,
            "lists",
            "2201,2202,2203,2204,"
                + String.join(",", extra.stream().map(String::valueOf).toList()));
    assertThat(all).hasSize(20);
    assertThat(LotCReads.keys(all).subList(0, 4)).containsExactly("2201", "2202", "2203", "2204");
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — chaque clé est exactement la page de GET /lists/{id}/cards (offset 0, même limit, mêmes filtres)")
  void groupedEqualsListRoute() {
    List<Map<String, String>> variants =
        List.of(
            params(),
            params("limit", "5"),
            params("limit", "500"),
            params("limit", "0"),
            params("q", "paiement"),
            params("status", "open", "due", "none,overdue"),
            params("mine", "1", "noMember", "1", "labels", "2401"));
    for (Map<String, String> v : variants) {
      Response g =
          t2.boardCards(owner(), T2Fixture.BOARD, merge(v, "lists", "2201,2202,2203,2204"));
      assertStatus(g, 200);
      JsonNode body = json(g);
      for (int list : List.of(2201, 2202, 2203, 2204)) {
        Response single = t2.listCards(owner(), list, v);
        assertStatus(single, 200);
        assertThat(body.get(String.valueOf(list)))
            .as("liste %d, variante %s", list, v)
            .isEqualTo(json(single));
      }
    }
  }

  private static Map<String, String> merge(Map<String, String> base, String... more) {
    Map<String, String> m = new java.util.LinkedHashMap<>(base);
    m.putAll(params(more));
    return m;
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — la première page du chargement groupé est la page d'offset 0 (pas d'offset accepté)")
  void groupedIgnoresOffset() {
    JsonNode body =
        grouped(owner(), T2Fixture.BOARD, "lists", "2204", "offset", "30", "limit", "10");
    assertThat(body.get("2204").get("offset").asInt()).isZero();
    assertThat(LotCReads.itemIds(body.get("2204")))
        .containsExactlyElementsOf(T2Fixture.bigListOrder().subList(0, 10));
  }

  @Test
  @DisplayName(
      "SC-LIST-006 (IDOR) — Dora, membre du tableau B seulement : les listes d'Alice ne sortent jamais")
  void groupedIdor() {
    JsonNode own = grouped(dora(), T2Fixture.BOARD_B, "lists", "2211,2201,2204,2202,2212");
    assertThat(LotCReads.keys(own)).containsExactly("2211");
    assertThat(own.toString())
        .doesNotContain("Carte T2")
        .doesNotContain("Carte lot")
        .doesNotContain("Paiement");
    assertThat(LotCReads.itemIds(own.get("2211")))
        .containsExactly(T2Fixture.CARD_B_1, T2Fixture.CARD_B_2);

    Response foreignBoard = t2.boardCards(dora(), T2Fixture.BOARD, params("lists", "2201,2202"));
    assertError(foreignBoard, 404, BOARD_NOT_FOUND);
    assertIndistinguishable(
        foreignBoard,
        t2.boardCards(dora(), 99_999_999, params("lists", "2201,2202")),
        "tableau d'Alice vu par Dora");
  }

  @Test
  @DisplayName(
      "SC-LIST-006 (IDOR) — Alice ne lit pas le tableau B : 404 « Tableau introuvable. » comme un tableau inexistant")
  void groupedOtherBoardIs404() {
    Response foreign = t2.boardCards(owner(), T2Fixture.BOARD_B, params("lists", "2211"));
    assertError(foreign, 404, BOARD_NOT_FOUND);
    assertIndistinguishable(
        foreign, t2.boardCards(owner(), 99_999_999, params("lists", "2211")), "tableau B");
    assertIndistinguishable(
        t2.boardCards(nonMember(), T2Fixture.BOARD, params("lists", "2201", "limit", "abc")),
        t2.boardCards(nonMember(), 99_999_999, params("lists", "2201", "limit", "abc")),
        "contrôle d'accès avant l'analyse des paramètres");
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — tableau dans la corbeille : 404 « Ce tableau est dans la corbeille. » pour un membre")
  void groupedTrashedBoard() {
    assertError(
        t2.boardCards(
            owner(),
            T2Fixture.TRASHED_BOARD,
            params("lists", String.valueOf(T2Fixture.TRASHED_BOARD_LIST))),
        404,
        "Ce tableau est dans la corbeille.");
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — identifiant de tableau non numérique : 404 « Ressource introuvable. » (E12)")
  void groupedBadBoardId() {
    assertStatus(t2.boardCards(owner(), T2Fixture.BOARD, params("lists", "2201")), 200); // témoin
    for (String id : List.of("abc", "0", "-1", "99999999999")) {
      assertError(get(owner(), "/api/boards/" + id + "/cards?lists=2201"), 404, NOT_FOUND);
    }
  }

  static Stream<Arguments> groupedMalformedQueries() {
    return Stream.of(
        Arguments.of("lists%5B%5D=2201", SymfonyQueryErrors.nonScalar("lists")),
        Arguments.of("q%5B%5D=a", SymfonyQueryErrors.nonScalar("q")),
        Arguments.of("limit=abc", SymfonyQueryErrors.notInt("limit")),
        Arguments.of("members%5B%5D=1", SymfonyQueryErrors.nonScalar("members")),
        Arguments.of("cf=x", SymfonyQueryErrors.CF_NOT_ARRAY),
        Arguments.of("due%5B%5D=day", SymfonyQueryErrors.nonScalar("due")),
        Arguments.of("status%5B%5D=done", SymfonyQueryErrors.nonScalar("status")),
        Arguments.of("mine=abc", SymfonyQueryErrors.notBool("mine")),
        Arguments.of("noMember=abc", SymfonyQueryErrors.notBool("noMember")),
        Arguments.of("noLabel=abc", SymfonyQueryErrors.notBool("noLabel")));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("groupedMalformedQueries")
  @DisplayName(
      "SC-LIST-006 — paramètre mal formé sur la route groupée (tableau, limit ou booléen invalide) : 400 et message exact de Symfony 8.1")
  void groupedMalformed(String rawQuery, String message) {
    assertError(
        get(owner(), Paths.boardCards(T2Fixture.BOARD) + "?lists=2201&" + rawQuery), 400, message);
  }

  // ------------------------------------------------------------------ SC-LIST-009 (côté
  // board-service)

  @Test
  @DisplayName(
      "SC-LIST-009 — tableau de 25 colonnes supplémentaires : le chargement groupé des colonnes"
          + " visibles tient en UNE réponse, chaque colonne avec son total exact")
  void columnsRevealedTogether() {
    List<Integer> extra = addTwentyFiveLists();
    LotCReads.insertOpenCards(T2Fixture.BOARD, extra.getFirst(), 6001, 700, 0, 12, "Colonne ");
    LotCReads.insertOpenCards(T2Fixture.BOARD, extra.get(1), 6101, 800, 0, 3, "Colonne ");
    LotCReads.syncCardSeq(T2Fixture.BOARD);
    String lists =
        String.join(
            ",",
            IntStream.concat(IntStream.of(2201, 2204), extra.stream().mapToInt(i -> i).limit(18))
                .mapToObj(String::valueOf)
                .toList());
    JsonNode body = grouped(owner(), T2Fixture.BOARD, "lists", lists, "limit", "10");
    assertThat(body).hasSize(20);
    assertThat(body.get("2204").get("items")).hasSize(10);
    assertThat(body.get("2204").get("total").asInt()).isEqualTo(75);
    assertThat(body.get(String.valueOf(extra.getFirst())).get("total").asInt()).isEqualTo(12);
    assertThat(body.get(String.valueOf(extra.getFirst())).get("items")).hasSize(10);
    assertThat(body.get(String.valueOf(extra.getFirst())).get("hasMore").asBoolean()).isTrue();
    assertThat(body.get(String.valueOf(extra.get(1))).get("total").asInt()).isEqualTo(3);
    assertThat(body.get(String.valueOf(extra.get(1))).get("hasMore").asBoolean()).isFalse();
    assertThat(body.get(String.valueOf(extra.get(2))).get("total").asInt()).isZero();
  }
}
