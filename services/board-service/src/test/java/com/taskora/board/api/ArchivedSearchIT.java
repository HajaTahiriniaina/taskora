package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotCReads;
import com.taskora.board.support.SymfonyQueryErrors;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ARCHIVE-005 (lecture des listes archivées : tri, {@code cardCount}), SC-ARCHIVE-006 (recherche
 * dans les cartes archivées : titre, description, numéro, pages de 30, exclusion des cartes dont la
 * liste est dans la corbeille) — {@code GET /boards/{id}/archived} et {@code GET
 * /boards/{id}/archived-lists}. Tri des cartes : {@code archivedAt} décroissant puis {@code id}
 * décroissant ; tri des listes : {@code archivedAt} décroissant puis {@code position, id}. Les
 * écritures (archiver, restaurer) sont couvertes par {@code ArchiveCardIT} et {@code
 * ArchiveListIT}.
 */
class ArchivedSearchIT extends T2ApiTestBase {
  private static final String BOARD_NOT_FOUND = "Tableau introuvable.";
  private static final int BOARD = T2Fixture.BOARD;
  private static final int SEVENTY = 2950;

  private JsonNode archived(String token, int board, String... query) {
    Response r = t2.archivedCards(token, board, params(query));
    assertStatus(r, 200);
    return json(r);
  }

  private List<Integer> archivedIds(String... query) {
    return LotCReads.itemIds(archived(owner(), BOARD, query));
  }

  /**
   * Tableau d'Alice avec 70 cartes archivées dont #12 « Paiement fournisseur » (SC-ARCHIVE-006).
   */
  private static void insertSeventyArchived() {
    BoardDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.board (id, title, description, background, created_at, owner_id,"
                + " card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES (2950, 'Archives 70',"
                + " NULL, 'sand', '2026-11-01 09:00:00', 1, 75, 1, NULL, NULL)",
            "INSERT INTO taskora.board_member (id, role, favorite, joined_at, board_id, user_id) VALUES"
                + " (29501, 'owner', 0, '2026-11-01 09:00:00', 2950, 1)",
            "INSERT INTO taskora.board_list (id, title, position, color, board_id, archived_at,"
                + " deleted_at, deleted_by_id) VALUES (2951, 'Colonne', 0, NULL, 2950, NULL, NULL, NULL),"
                + " (2952, 'Colonne supprimée', 1, NULL, 2950, NULL, '2026-11-20 08:00:00', 1)",
            "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
                + " priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id,"
                + " archived_at, deleted_at, deleted_by_id) SELECT 7000 + x.n, IF(x.n = 12, 'Paiement"
                + " fournisseur', CONCAT('Dossier ', CHAR(97 + x.n DIV 26 USING utf8mb4), CHAR(97 + x.n MOD"
                + " 26 USING utf8mb4))), IF(x.n = 20, 'Remboursement trimestriel', NULL), -1, NULL, 0, NULL,"
                + " 'none', '2026-10-01 08:00:00', 2951, 1, x.n, 2950, NULL, TIMESTAMPADD(MINUTE, x.n,"
                + " '2026-11-01 08:00:00'), NULL, NULL FROM "
                + LotCReads.nums(70)
                + " x",
            // à exclure : archivée ET en corbeille (71, 72), archivées dans une liste en corbeille
            // (73, 74),
            // ouverte (75)
            "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
                + " priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id,"
                + " archived_at, deleted_at, deleted_by_id) VALUES"
                + " (7101, 'Dossier supprimé A', NULL, -1, NULL, 0, NULL, 'none', '2026-10-01 08:00:00', 2951, 1, 71, 2950, NULL, '2026-11-10 08:00:00', '2026-11-21 08:00:00', 1),"
                + " (7102, 'Dossier supprimé B', NULL, -1, NULL, 0, NULL, 'none', '2026-10-01 08:00:00', 2951, 1, 72, 2950, NULL, '2026-11-10 08:00:00', '2026-11-21 08:00:00', 1),"
                + " (7103, 'Dossier de liste supprimée A', NULL, -1, NULL, 0, NULL, 'none', '2026-10-01 08:00:00', 2952, 1, 73, 2950, NULL, '2026-11-10 08:00:00', NULL, NULL),"
                + " (7104, 'Dossier de liste supprimée B', NULL, -1, NULL, 0, NULL, 'none', '2026-10-01 08:00:00', 2952, 1, 74, 2950, NULL, '2026-11-10 08:00:00', NULL, NULL),"
                + " (7105, 'Dossier ouvert', NULL, 0, NULL, 0, NULL, 'none', '2026-10-01 08:00:00', 2951, 1, 75, 2950, NULL, NULL, NULL, NULL)"));
  }

  private static List<Integer> descending(int from, int toInclusive) {
    List<Integer> ids = new ArrayList<>();
    for (int id = from; id >= toInclusive; id--) {
      ids.add(id);
    }
    return ids;
  }

  // ------------------------------------------------------------------ SC-ARCHIVE-006

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — 70 cartes archivées : pages 30, 30, 10 (offset 0, 30, 60), total 70, du plus"
          + " récemment archivé au plus ancien")
  void pagesOf30() {
    insertSeventyArchived();
    JsonNode p0 = archived(owner(), SEVENTY, "offset", "0");
    JsonNode p1 = archived(owner(), SEVENTY, "offset", "30");
    JsonNode p2 = archived(owner(), SEVENTY, "offset", "60");
    assertThat(LotCReads.itemIds(p0)).containsExactlyElementsOf(descending(7070, 7041));
    assertThat(LotCReads.itemIds(p1)).containsExactlyElementsOf(descending(7040, 7011));
    assertThat(LotCReads.itemIds(p2)).containsExactlyElementsOf(descending(7010, 7001));
    for (JsonNode p : List.of(p0, p1, p2)) {
      assertThat(p.get("total").asInt())
          .as("total : ni la corbeille, ni les listes en corbeille, ni les cartes ouvertes")
          .isEqualTo(70);
    }
    assertThat(p0.get("hasMore").asBoolean()).isTrue();
    assertThat(p1.get("hasMore").asBoolean()).isTrue();
    assertThat(p2.get("hasMore").asBoolean()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — offset négatif devient 0 ; offset au-delà du total : items vides, hasMore false ; limit ignoré (30)")
  void offsetBounds() {
    insertSeventyArchived();
    assertThat(LotCReads.itemIds(archived(owner(), SEVENTY, "offset", "-5")))
        .containsExactlyElementsOf(descending(7070, 7041));
    assertThat(LotCReads.itemIds(archived(owner(), SEVENTY)))
        .containsExactlyElementsOf(descending(7070, 7041));
    JsonNode beyond = archived(owner(), SEVENTY, "offset", "70");
    assertThat(beyond.get("items")).isEmpty();
    assertThat(beyond.get("hasMore").asBoolean()).isFalse();
    assertThat(beyond.get("total").asInt()).isEqualTo(70);
    assertThat(archived(owner(), SEVENTY, "offset", "65").get("items")).hasSize(5);
    assertThat(archived(owner(), SEVENTY, "limit", "5").get("items"))
        .as("taille de page fixe : 30")
        .hasSize(30);
    assertThat(archived(owner(), SEVENTY, "offset", "100000").get("items")).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — q=paie trouve « Paiement fournisseur » par le titre ; q=#12, q=12, q=0012 par le numéro")
  void searchByTitleAndNumber() {
    insertSeventyArchived();
    for (String q :
        List.of("paie", "PAIE", "  paie  ", "Paiement fournisseur", "#12", "12", "0012", " #12 ")) {
      JsonNode page = archived(owner(), SEVENTY, "q", q);
      assertThat(LotCReads.itemIds(page)).as("q=%s", q).containsExactly(7012);
      assertThat(page.get("total").asInt()).as("q=%s", q).isEqualTo(1);
      assertThat(page.get("hasMore").asBoolean()).isFalse();
    }
    assertThat(LotCReads.itemIds(archived(owner(), SEVENTY, "q", "#7"))).containsExactly(7007);
    assertThat(LotCReads.itemIds(archived(owner(), SEVENTY, "q", "70"))).containsExactly(7070);
    assertThat(LotCReads.itemIds(archived(owner(), SEVENTY, "q", "1"))).containsExactly(7001);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — la description est cherchée aussi ; % et _ sont littéraux ; q blanc : toutes les cartes")
  void searchByDescriptionAndLiterals() {
    insertSeventyArchived();
    assertThat(LotCReads.itemIds(archived(owner(), SEVENTY, "q", "rembours")))
        .containsExactly(7020);
    assertThat(LotCReads.itemIds(archived(owner(), SEVENTY, "q", "REMBOURSEMENT TRIM")))
        .containsExactly(7020);
    assertThat(archived(owner(), SEVENTY, "q", "%").get("items")).isEmpty();
    assertThat(archived(owner(), SEVENTY, "q", "_").get("items")).isEmpty();
    assertThat(archived(owner(), SEVENTY, "q", "Dossier _a").get("items")).isEmpty();
    assertThat(archived(owner(), SEVENTY, "q", "   ").get("total").asInt()).isEqualTo(70);
    assertThat(archived(owner(), SEVENTY, "q", "").get("total").asInt()).isEqualTo(70);
    assertThat(archived(owner(), SEVENTY, "q", "Dossier").get("total").asInt())
        .as("69 titres « Dossier »")
        .isEqualTo(69);
    assertThat(archived(owner(), SEVENTY, "q", "Dossier", "offset", "60").get("items")).hasSize(9);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — exclusions : carte archivée ET en corbeille, carte archivée d'une liste en corbeille,"
          + " carte ouverte ne sortent jamais, même nommées par q")
  void exclusions() {
    insertSeventyArchived();
    for (String q :
        List.of("supprimé", "liste supprimée", "ouvert", "#71", "#72", "#73", "#74", "#75", "75")) {
      JsonNode page = archived(owner(), SEVENTY, "q", q);
      assertThat(page.get("items")).as("q=%s", q).isEmpty();
      assertThat(page.get("total").asInt()).as("q=%s", q).isZero();
    }
    List<Integer> all = new ArrayList<>();
    for (int offset = 0; offset < 70; offset += 30) {
      all.addAll(LotCReads.itemIds(archived(owner(), SEVENTY, "offset", String.valueOf(offset))));
    }
    assertThat(all)
        .doesNotContain(7101, 7102, 7103, 7104, 7105)
        .hasSize(70)
        .doesNotHaveDuplicates();
  }

  // ------------------------------------------------------------------ SC-ARCHIVE-006 : jeu T2

  /** Cartes archivées de plus : liste archivée (incluse) et liste en corbeille (exclue). */
  private static void addArchivedInOtherLists() {
    LotCReads.insertCard(
        BOARD,
        T2Fixture.LIST_ARCHIVED_2,
        3331,
        60,
        "Carte archivée de l'autre liste",
        null,
        -1,
        "2026-11-13 08:00:00",
        null,
        null);
    LotCReads.insertCard(
        BOARD,
        T2Fixture.LIST_TRASHED,
        3330,
        61,
        "Carte archivée en corbeille de liste",
        null,
        -1,
        "2026-11-14 08:00:00",
        null,
        null);
    LotCReads.syncCardSeq(BOARD);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — tableau T2 : tri archivedAt DESC puis id DESC (3312 avant 3007 au même instant), liste"
          + " archivée incluse, liste en corbeille exclue")
  void orderAndScopeOnT2Board() {
    assertThat(archivedIds()).containsExactly(3312, 3007, 3006);
    addArchivedInOtherLists();
    JsonNode page = archived(owner(), BOARD);
    assertThat(LotCReads.itemIds(page)).containsExactly(3331, 3312, 3007, 3006);
    assertThat(page.get("total").asInt()).isEqualTo(4);
    assertThat(page.get("hasMore").asBoolean()).isFalse();
    assertThat(page.get("items"))
        .extracting(i -> i.get("listTitle").asString())
        .containsExactly("Autre liste archivée", "Liste archivée", "À faire", "À faire");
    assertThat(page.toString())
        .doesNotContain("Carte supprimée")
        .doesNotContain("en corbeille de liste");
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — carte archivée : champs de la carte, position −1, archivedAt de Paris, listTitle")
  void archivedCardFields() {
    JsonNode c = archived(owner(), BOARD).get("items").get(1);
    assertThat(c.get("id").asInt()).isEqualTo(3007);
    assertThat(c.get("number").asInt()).isEqualTo(7);
    assertThat(c.get("title").asString()).isEqualTo("Carte archivée 2");
    assertThat(c.get("description").asString()).isEqualTo("texte archivé");
    assertThat(c.get("position").asInt()).isEqualTo(-1);
    assertThat(c.get("listId").asInt()).isEqualTo(T2Fixture.LIST_TODO);
    assertThat(c.get("listTitle").asString()).isEqualTo("À faire");
    assertThat(c.get("completed").asBoolean()).isFalse();
    assertThat(c.get("dueDate").isNull()).isTrue();
    assertThat(c.get("labelIds")).isEmpty();
    assertThat(c.get("assignees")).isEmpty();
    assertAtom(c.get("archivedAt"), "2026-11-12T08:00:00+01:00");
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — recherche sur le tableau T2 : titre, description, numéro (#6, #42), accents et casse libres")
  void searchOnT2Board() {
    assertThat(archivedIds("q", "archiv")).containsExactly(3312, 3007, 3006);
    assertThat(archivedIds("q", "ARCHIVÉE 1")).containsExactly(3006);
    assertThat(archivedIds("q", "archivee 2")).containsExactly(3007);
    assertThat(archivedIds("q", "texte")).containsExactly(3007);
    assertThat(archivedIds("q", "#6")).containsExactly(3006);
    assertThat(archivedIds("q", "42")).containsExactly(3312);
    assertThat(archivedIds("q", "Carte T2-A")).as("une carte ouverte").isEmpty();
    assertThat(archivedIds("q", "supprim")).as("cartes en corbeille").isEmpty();
    assertThat(archivedIds("q", "dans liste")).containsExactly(3312);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 (P-T3-1) — q trimé puis coupé à 100 points de code : la suite est ignorée, un q"
          + " de 100 points de code est inchangé, un emoji n'est jamais coupé")
  void queryCutAt100CodePoints() {
    String letters = "a".repeat(99) + "b";
    String emoji = "c".repeat(99) + "\uD83D\uDE00";
    LotCReads.insertCard(
        BOARD, T2Fixture.LIST_TODO, 3340, 62, letters, null, -1, "2026-11-16 08:00:00", null, null);
    LotCReads.insertCard(
        BOARD, T2Fixture.LIST_TODO, 3341, 63, emoji, null, -1, "2026-11-17 08:00:00", null, null);
    LotCReads.syncCardSeq(BOARD);

    assertThat(archivedIds("q", letters)).as("100 points de code").containsExactly(3340);
    assertThat(archivedIds("q", letters + "zzz")).as("103 points de code").containsExactly(3340);
    assertThat(archivedIds("q", "  " + letters + "zzz  "))
        .as("trim avant la coupe")
        .containsExactly(3340);
    assertThat(archivedIds("q", "a".repeat(99) + "z")).as("le 100e point de code compte").isEmpty();
    assertThat(archivedIds("q", emoji)).as("emoji en 100e position").containsExactly(3341);
    assertThat(archivedIds("q", emoji + "zzz")).as("emoji gardé entier").containsExactly(3341);
  }

  // ------------------------------------------------------------------ accès, erreurs

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 (IDOR) — l'archive du tableau B n'apparaît jamais dans celle du tableau d'Alice")
  void otherBoardArchiveNeverLeaks() {
    LotCReads.insertCard(
        T2Fixture.BOARD_B,
        T2Fixture.LIST_B_OPEN,
        3150,
        4,
        "Carte B archivée",
        "secret du tableau B",
        -1,
        "2026-11-18 08:00:00",
        null,
        null);
    assertThat(archivedIds("q", "Carte B")).isEmpty();
    assertThat(archivedIds("q", "secret")).isEmpty();
    assertThat(archivedIds("q", "#4")).as("numéro 4 de B, pas du tableau d'Alice").isEmpty();
    assertThat(archived(owner(), BOARD).toString())
        .doesNotContain("Carte B")
        .doesNotContain("secret du tableau B");
    assertThat(LotCReads.itemIds(archived(eve(), T2Fixture.BOARD_B))).containsExactly(3150);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — non-membre ≡ tableau inexistant (404 « Tableau introuvable. », mêmes en-têtes), même avec q")
  void nonMemberIndistinguishable() {
    Response foreign = t2.archivedCards(nonMember(), BOARD, params("q", "archiv"));
    assertError(foreign, 404, BOARD_NOT_FOUND);
    assertIndistinguishable(
        foreign, t2.archivedCards(nonMember(), 99_999_999, params("q", "archiv")), "archives");
    assertIndistinguishable(
        get(nonMember(), Paths.archivedCards(BOARD) + "?offset=abc"),
        get(nonMember(), Paths.archivedCards(99_999_999) + "?offset=abc"),
        "accès avant analyse des paramètres");
    assertError(t2.archivedCards(owner(), T2Fixture.BOARD_B, params()), 404, BOARD_NOT_FOUND);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — tableau dans la corbeille : 404 « Ce tableau est dans la corbeille. » pour un membre ; sans jeton : 401")
  void trashedBoardAndAnonymous() {
    assertError(
        t2.archivedCards(owner(), T2Fixture.TRASHED_BOARD, params()),
        404,
        "Ce tableau est dans la corbeille.");
    assertAuthError(get(null, Paths.archivedCards(BOARD)), "JWT Token not found");
    assertAuthError(get(null, Paths.archivedLists(BOARD)), "JWT Token not found");
  }

  static Stream<Arguments> malformedQueries() {
    return Stream.of(
        Arguments.of("offset=abc", SymfonyQueryErrors.notInt("offset")),
        Arguments.of("offset=1.5", SymfonyQueryErrors.notInt("offset")),
        Arguments.of("offset=", SymfonyQueryErrors.notInt("offset")),
        Arguments.of("offset%5B%5D=1", SymfonyQueryErrors.arrayGiven("offset")),
        Arguments.of("q%5B%5D=a", SymfonyQueryErrors.nonScalar("q")),
        Arguments.of("q%5Bk%5D=a", SymfonyQueryErrors.nonScalar("q")));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("malformedQueries")
  @DisplayName(
      "SC-ARCHIVE-006 — offset non entier ou q en tableau : 400 et message exact de Symfony 8.1, jamais 5xx")
  void malformed(String raw, String message) {
    assertError(get(owner(), Paths.archivedCards(BOARD) + "?" + raw), 400, message);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — identifiant de tableau non numérique : 404 « Ressource introuvable. » (E12)")
  void badBoardId() {
    assertStatus(t2.archivedCards(owner(), BOARD, params()), 200); // témoins : un membre lit
    assertStatus(t2.archivedLists(owner(), BOARD), 200);
    for (String id : List.of("abc", "0", "-1", "99999999999")) {
      assertError(get(owner(), "/api/boards/" + id + "/archived"), 404, "Ressource introuvable.");
      assertError(
          get(owner(), "/api/boards/" + id + "/archived-lists"), 404, "Ressource introuvable.");
    }
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — la lecture des archives n'écrit rien (aucune donnée, aucun message d'outbox)")
  void readsDoNotWrite() {
    assertNoWrites(() -> {
      archivedIds("q", "archiv");
      assertStatus(t2.archivedLists(owner(), BOARD), 200);
    });
  }

  // ------------------------------------------------------------------ SC-ARCHIVE-005 : listes
  // archivées

  private JsonNode archivedLists(String token, int board) {
    Response r = t2.archivedLists(token, board);
    assertStatus(r, 200);
    return json(r);
  }

  private static List<Integer> idsOf(JsonNode array) {
    List<Integer> ids = new ArrayList<>();
    array.forEach(i -> ids.add(i.get("id").asInt()));
    return ids;
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — tableau T2 : deux listes archivées au même instant (position 4 puis 6), cardCount ="
          + " cartes ni archivées ni en corbeille")
  void archivedListsOfT2Board() {
    JsonNode lists = archivedLists(owner(), BOARD);
    assertThat(idsOf(lists)).containsExactly(T2Fixture.LIST_ARCHIVED, T2Fixture.LIST_ARCHIVED_2);
    JsonNode first = lists.get(0);
    assertThat(first.get("title").asString()).isEqualTo("Liste archivée");
    assertThat(first.get("position").asInt()).isEqualTo(4);
    assertThat(first.get("color").isNull()).isTrue();
    assertThat(first.get("cardCount").asInt()).as("3310 et 3311 ; 3312 est archivée").isEqualTo(2);
    assertAtom(first.get("archivedAt"), "2026-11-15T08:00:00+01:00");
    assertThat(lists.get(1).get("cardCount").asInt()).isZero();
    assertThat(lists.toString())
        .doesNotContain("Liste dans la corbeille")
        .doesNotContain("À faire");
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — tri archivedAt DESC puis position puis id ; liste archivée ET en corbeille exclue ; couleur relue")
  void archivedListsOrder() {
    LotCReads.insertList(BOARD, 2291, "Archivée récente", 9, "2026-11-20 08:00:00", null);
    LotCReads.insertList(BOARD, 2292, "Archivée ancienne", 10, "2026-11-01 08:00:00", null);
    LotCReads.insertList(
        BOARD, 2293, "Archivée puis supprimée", 11, "2026-11-22 08:00:00", "2026-11-23 08:00:00");
    // même instant que 2205 et 2207 : la position départage (3 avant 4), puis l'id (2205 avant
    // 2295)
    LotCReads.insertList(BOARD, 2294, "Même instant, position 3", 3, "2026-11-15 08:00:00", null);
    LotCReads.insertList(BOARD, 2295, "Même instant, position 4", 4, "2026-11-15 08:00:00", null);
    BoardDatabase.rootExecute("UPDATE taskora.board_list SET color = '#ef4444' WHERE id = 2291");
    JsonNode lists = archivedLists(owner(), BOARD);
    assertThat(idsOf(lists)).containsExactly(2291, 2294, 2205, 2295, 2207, 2292);
    assertThat(lists.get(0).get("color").asString()).isEqualTo("#ef4444");
    assertThat(lists.toString()).doesNotContain("Archivée puis supprimée");
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — liste archivée de 10 cartes : cardCount 10 (les archivées et la corbeille ne comptent pas)")
  void cardCountOfArchivedList() {
    LotCReads.insertList(BOARD, 2290, "Liste B de 10 cartes", 8, "2026-11-25 08:00:00", null);
    LotCReads.insertOpenCards(BOARD, 2290, 5001, 300, 0, 10, "Carte ");
    LotCReads.insertCard(
        BOARD, 2290, 5101, 400, "Archivée", null, -1, "2026-11-10 08:00:00", null, null);
    LotCReads.insertCard(
        BOARD, 2290, 5102, 401, "Supprimée", null, -1, null, "2026-11-10 08:00:00", Fixture.ALICE);
    LotCReads.syncCardSeq(BOARD);
    JsonNode lists = archivedLists(owner(), BOARD);
    assertThat(idsOf(lists)).startsWith(2290);
    assertThat(lists.get(0).get("cardCount").asInt()).isEqualTo(10);
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — aucune liste archivée : tableau vide ; tableau B : lecture refusée comme un tableau inexistant")
  void emptyAndForeign() {
    assertThat(archivedLists(eve(), T2Fixture.BOARD_B)).hasSize(1);
    BoardDatabase.rootExecute(
        "UPDATE taskora.board_list SET archived_at = NULL WHERE board_id = 2102");
    JsonNode none = archivedLists(eve(), T2Fixture.BOARD_B);
    assertThat(none.isArray()).isTrue();
    assertThat(none).isEmpty();
    Response foreign = t2.archivedLists(nonMember(), BOARD);
    assertError(foreign, 404, BOARD_NOT_FOUND);
    assertIndistinguishable(foreign, t2.archivedLists(nonMember(), 99_999_999), "listes archivées");
    assertError(
        t2.archivedLists(owner(), T2Fixture.TRASHED_BOARD),
        404,
        "Ce tableau est dans la corbeille.");
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-005 — tout membre lit les archives (member, admin) ; la liste archivée du tableau B n'apparaît pas chez Alice")
  void membersReadArchives() {
    assertThat(idsOf(archivedLists(member(), BOARD)))
        .containsExactly(T2Fixture.LIST_ARCHIVED, T2Fixture.LIST_ARCHIVED_2);
    assertThat(idsOf(archivedLists(admin(), BOARD)))
        .containsExactly(T2Fixture.LIST_ARCHIVED, T2Fixture.LIST_ARCHIVED_2);
    assertThat(archivedIds()).containsExactly(3312, 3007, 3006);
    assertThat(LotCReads.itemIds(archived(member(), BOARD))).containsExactly(3312, 3007, 3006);
    assertThat(archivedLists(owner(), BOARD).toString()).doesNotContain("Liste B archivée");
  }
}
