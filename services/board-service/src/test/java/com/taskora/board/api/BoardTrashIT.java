package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotCReads;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-001, 002, 004, 010 (lecture) — {@code GET /boards/{id}/trash} : listes et cartes
 * elles-mêmes dans la corbeille, ordres ({@code deletedAt} décroissant puis {@code id} croissant),
 * {@code cardCount}, {@code deletedBy} (nom ou null), {@code purgeAt} = {@code deletedAt} + 30
 * jours CALENDAIRES à l'heure de Paris (y compris à travers un changement d'heure), 300 cartes au
 * plus, {@code retentionDays} 30. Les écritures (mise à la corbeille, restauration) sont couvertes
 * par {@code TrashCardIT} et {@code TrashListIT}.
 */
class BoardTrashIT extends T2ApiTestBase {
  private static final int BOARD = T2Fixture.BOARD;

  private JsonNode trash(String token, int board) {
    Response r = t2.trash(token, board);
    assertStatus(r, 200);
    return json(r);
  }

  private JsonNode trash() {
    return trash(owner(), BOARD);
  }

  private static JsonNode byId(JsonNode array, int id) {
    for (JsonNode n : array) {
      if (n.get("id").asInt() == id) {
        return n;
      }
    }
    throw new AssertionError("id " + id + " absent de " + array);
  }

  private static List<Integer> idsOf(JsonNode array) {
    List<Integer> ids = new ArrayList<>();
    array.forEach(i -> ids.add(i.get("id").asInt()));
    return ids;
  }

  // ------------------------------------------------------------------ SC-TRASH-001 : cartes

  @Test
  @DisplayName(
      "SC-TRASH-001 — la carte supprimée est listée avec deletedBy = le nom de son auteur et purgeAt ="
          + " deletedAt + 30 jours ; retentionDays 30")
  void trashedCardListed() {
    JsonNode body = trash();
    assertThat(body.get("retentionDays").asInt()).isEqualTo(30);
    JsonNode card = byId(body.get("cards"), T2Fixture.CARD_TRASHED);
    assertThat(card.get("number").asInt()).isEqualTo(8);
    assertThat(card.get("title").asString()).isEqualTo("Carte supprimée");
    assertThat(card.get("listId").asInt()).isEqualTo(T2Fixture.LIST_TODO);
    assertThat(card.get("listTitle").asString()).isEqualTo("À faire");
    assertThat(card.get("listDeleted").asBoolean()).isFalse();
    assertThat(card.get("archived").asBoolean()).isFalse();
    assertThat(card.get("deletedBy").asString()).isEqualTo("Alice Martin");
    assertAtom(card.get("deletedAt"), "2026-11-24T09:00:00+01:00");
    assertAtom(card.get("purgeAt"), "2026-12-24T09:00:00+01:00");
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — ordre des cartes : deletedAt décroissant puis id croissant ; seules les cartes ELLES-MÊMES"
          + " supprimées (pas celles d'une liste supprimée)")
  void cardsOrderAndScope() {
    JsonNode cards = trash().get("cards");
    assertThat(idsOf(cards))
        .as("3008 et 3009 le 24/11 à 09:00 (id croissant), puis 3323 le 23/11")
        .containsExactly(
            T2Fixture.CARD_TRASHED,
            T2Fixture.CARD_ARCHIVED_AND_TRASHED,
            T2Fixture.CARD_TRASHED_BEFORE_LIST);
    assertThat(cards.toString()).doesNotContain("Carte de liste supprimée");
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — carte archivée puis supprimée : archived true, supprimée par Bruno ; carte supprimée avant"
          + " sa liste : listDeleted true et deletedBy null (auteur inconnu)")
  void cardFlags() {
    JsonNode cards = trash().get("cards");
    JsonNode archived = byId(cards, T2Fixture.CARD_ARCHIVED_AND_TRASHED);
    assertThat(archived.get("archived").asBoolean()).isTrue();
    assertThat(archived.get("deletedBy").asString()).isEqualTo("Bruno Admin");
    JsonNode beforeList = byId(cards, T2Fixture.CARD_TRASHED_BEFORE_LIST);
    assertThat(beforeList.get("listDeleted").asBoolean()).isTrue();
    assertThat(beforeList.get("listId").asInt()).isEqualTo(T2Fixture.LIST_TRASHED);
    assertThat(beforeList.get("listTitle").asString()).isEqualTo("Liste dans la corbeille");
    assertThat(beforeList.get("deletedBy").isNull()).isTrue();
    assertAtom(beforeList.get("deletedAt"), "2026-11-23T09:00:00+01:00");
    assertAtom(beforeList.get("purgeAt"), "2026-12-23T09:00:00+01:00");
  }

  // ------------------------------------------------------------------ SC-TRASH-002 / 004 : listes

  @Test
  @DisplayName(
      "SC-TRASH-002 — listes supprimées au même instant : id croissant ; cardCount = cartes de la liste hors"
          + " corbeille (3 pour 2206 : 3323 est supprimée), 0 pour 2208")
  void listsOrderAndCardCount() {
    JsonNode lists = trash().get("lists");
    assertThat(idsOf(lists)).containsExactly(T2Fixture.LIST_TRASHED, T2Fixture.LIST_TRASHED_2);
    JsonNode first = lists.get(0);
    assertThat(first.get("title").asString()).isEqualTo("Liste dans la corbeille");
    assertThat(first.get("position").asInt()).isEqualTo(5);
    assertThat(first.get("color").isNull()).isTrue();
    assertThat(first.get("archivedAt").isNull()).isTrue();
    assertThat(first.get("cardCount").asInt()).isEqualTo(3);
    assertThat(first.get("deletedBy").asString()).isEqualTo("Alice Martin");
    assertAtom(first.get("deletedAt"), "2026-11-24T08:00:00+01:00");
    assertAtom(first.get("purgeAt"), "2026-12-24T08:00:00+01:00");
    assertThat(lists.get(1).get("cardCount").asInt()).isZero();
    assertThat(lists.toString()).doesNotContain("Liste archivée").doesNotContain("À faire");
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 — liste de 10 cartes supprimée : la corbeille affiche la liste avec cardCount 10")
  void tenCardsList() {
    LotCReads.insertList(BOARD, 2296, "Liste de 10 cartes", 8, null, "2026-11-25 08:00:00");
    LotCReads.insertOpenCards(BOARD, 2296, 5001, 300, 0, 10, "Carte ");
    LotCReads.syncCardSeq(BOARD);
    JsonNode lists = trash().get("lists");
    assertThat(idsOf(lists)).startsWith(2296);
    assertThat(lists.get(0).get("cardCount").asInt()).isEqualTo(10);
    assertThat(trash().get("cards").toString())
        .as("les cartes d'une liste supprimée ne sont pas listées seules")
        .doesNotContain("Carte 1");
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 — cardCount compte les cartes archivées de la liste mais pas celles qui sont elles-mêmes"
          + " dans la corbeille")
  void cardCountIncludesArchivedNotTrashed() {
    LotCReads.insertCard(
        BOARD,
        T2Fixture.LIST_TRASHED_2,
        3340,
        62,
        "Archivée dans liste supprimée",
        null,
        -1,
        "2026-11-10 08:00:00",
        null,
        null);
    LotCReads.insertCard(
        BOARD,
        T2Fixture.LIST_TRASHED_2,
        3341,
        63,
        "Supprimée dans liste supprimée",
        null,
        -1,
        null,
        "2026-11-23 09:00:00",
        Fixture.ALICE);
    LotCReads.syncCardSeq(BOARD);
    JsonNode body = trash();
    assertThat(byId(body.get("lists"), T2Fixture.LIST_TRASHED_2).get("cardCount").asInt())
        .isEqualTo(1);
    assertThat(idsOf(body.get("cards"))).contains(3341).doesNotContain(3340);
  }

  @Test
  @DisplayName(
      "SC-TRASH-002 — ordre des listes : deletedAt décroissant puis id croissant (égalité à 24/11 08:00 : 2206, 2208, 2297)")
  void listsOrderWithTies() {
    LotCReads.insertList(BOARD, 2296, "Supprimée récemment", 8, null, "2026-11-25 08:00:00");
    LotCReads.insertList(BOARD, 2297, "Supprimée en même temps", 9, null, "2026-11-24 08:00:00");
    LotCReads.insertList(
        BOARD, 2298, "Supprimée il y a longtemps", 10, null, "2026-11-01 08:00:00");
    assertThat(idsOf(trash().get("lists"))).containsExactly(2296, 2206, 2208, 2297, 2298);
  }

  @Test
  @DisplayName(
      "SC-TRASH-004 — liste archivée puis supprimée : listée dans la corbeille avec son archivedAt, absente des"
          + " archives (elle y revient à la restauration)")
  void archivedThenTrashedList() {
    LotCReads.insertList(
        BOARD, 2293, "Archivée puis supprimée", 9, "2026-11-22 08:00:00", "2026-11-26 08:00:00");
    JsonNode inTrash = byId(trash().get("lists"), 2293);
    assertAtom(inTrash.get("archivedAt"), "2026-11-22T08:00:00+01:00");
    assertAtom(inTrash.get("deletedAt"), "2026-11-26T08:00:00+01:00");
    assertThat(idsOf(json(t2.archivedLists(owner(), BOARD)))).doesNotContain(2293);
  }

  // ------------------------------------------------------------------ SC-TRASH-010 : purgeAt,
  // heure de Paris

  static Stream<Arguments> purgeAtAcrossClockChanges() {
    return Stream.of(
        Arguments.of(
            "2026-11-24 09:00:00",
            "2026-11-24T09:00:00+01:00",
            "2026-12-24T09:00:00+01:00",
            "hiver"),
        Arguments.of(
            "2026-06-15 00:00:00", "2026-06-15T00:00:00+02:00", "2026-07-15T00:00:00+02:00", "été"),
        Arguments.of(
            "2026-10-20 10:00:00",
            "2026-10-20T10:00:00+02:00",
            "2026-11-19T10:00:00+01:00",
            "fin de l'heure d'été (25/10) : même heure murale, décalage +01:00"),
        Arguments.of(
            "2026-10-10 12:00:00",
            "2026-10-10T12:00:00+02:00",
            "2026-11-09T12:00:00+01:00",
            "fin de l'heure d'été, autre date"),
        Arguments.of(
            "2026-03-10 09:00:00",
            "2026-03-10T09:00:00+01:00",
            "2026-04-09T09:00:00+02:00",
            "début de l'heure d'été (29/03) : décalage +02:00"),
        Arguments.of(
            "2026-02-27 02:30:00",
            "2026-02-27T02:30:00+01:00",
            "2026-03-29T03:30:00+02:00",
            "heure inexistante (02:30 le 29/03) : décalage vers l'avant"),
        Arguments.of(
            "2026-09-25 02:30:00",
            "2026-09-25T02:30:00+02:00",
            "2026-10-25T02:30:00+02:00",
            "heure ambiguë (02:30 le 25/10) : première occurrence, +02:00"),
        Arguments.of(
            "2026-12-05 23:59:59",
            "2026-12-05T23:59:59+01:00",
            "2027-01-04T23:59:59+01:00",
            "changement d'année"));
  }

  @ParameterizedTest(name = "[{index}] {3}")
  @MethodSource("purgeAtAcrossClockChanges")
  @DisplayName(
      "SC-TRASH-010 — purgeAt = deletedAt + 30 jours CALENDAIRES à l'heure de Paris (carte), y compris à"
          + " travers un changement d'heure")
  void purgeAtOfCard(String stored, String deletedAt, String purgeAt, String label) {
    LotCReads.insertCard(
        BOARD,
        T2Fixture.LIST_EMPTY,
        3350,
        70,
        "Carte datée",
        null,
        -1,
        null,
        stored,
        Fixture.BRUNO);
    LotCReads.syncCardSeq(BOARD);
    JsonNode card = byId(trash().get("cards"), 3350);
    assertAtom(card.get("deletedAt"), deletedAt);
    assertAtom(card.get("purgeAt"), purgeAt);
    assertThat(card.get("deletedBy").asString()).isEqualTo("Bruno Admin");
  }

  @ParameterizedTest(name = "[{index}] {3}")
  @MethodSource("purgeAtAcrossClockChanges")
  @DisplayName("SC-TRASH-010 — même règle pour une liste supprimée")
  void purgeAtOfList(String stored, String deletedAt, String purgeAt, String label) {
    LotCReads.insertList(BOARD, 2299, "Liste datée", 20, null, stored);
    JsonNode list = byId(trash().get("lists"), 2299);
    assertAtom(list.get("deletedAt"), deletedAt);
    assertAtom(list.get("purgeAt"), purgeAt);
  }

  @Test
  @DisplayName(
      "SC-TRASH-010 — 30 jours calendaires et non 720 heures : le 20/10 à 10:00, purgeAt reste 10:00 heure murale")
  void calendarDaysNotHours() {
    LotCReads.insertCard(
        BOARD,
        T2Fixture.LIST_EMPTY,
        3350,
        70,
        "Carte datée",
        null,
        -1,
        null,
        "2026-10-20 10:00:00",
        Fixture.ALICE);
    JsonNode card = byId(trash().get("cards"), 3350);
    assertThat(card.get("purgeAt").asString()).startsWith("2026-11-19T10:00:00");
    assertThat(card.get("purgeAt").asString()).doesNotStartWith("2026-11-19T09:00:00");
  }

  // ------------------------------------------------------------------ SC-TRASH-001 : 300 cartes au
  // plus

  @Test
  @DisplayName(
      "SC-TRASH-001 — 300 cartes au plus (323 supprimées) : les 300 plus récentes, ordre deletedAt DESC puis id ASC,"
          + " calculé en mémoire à partir de la base")
  void threeHundredCardsMaximum() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
            + " priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id,"
            + " archived_at, deleted_at, deleted_by_id) SELECT 8000 + x.n, CONCAT('Supprimée ', x.n),"
            + " NULL, -1, NULL, 0, NULL, 'none', '2026-10-01 08:00:00', 2203, 1, 1000 + x.n, 2101, NULL,"
            + " NULL, TIMESTAMPADD(SECOND, x.n DIV 4, '2026-11-01 08:00:00'), 1 FROM "
            + LotCReads.nums(320)
            + " x");
    LotCReads.syncCardSeq(BOARD);

    List<Map<String, Object>> rows =
        BoardDatabase.query(
            "SELECT id, deleted_at FROM taskora.card WHERE board_id = ? AND deleted_at IS NOT NULL",
            BOARD);
    assertThat(rows).hasSize(323);
    List<Integer> expected =
        rows.stream()
            .sorted(
                Comparator.comparing((Map<String, Object> r) -> (LocalDateTime) r.get("deleted_at"))
                    .reversed()
                    .thenComparing(r -> ((Number) r.get("id")).intValue()))
            .limit(300)
            .map(r -> ((Number) r.get("id")).intValue())
            .toList();

    JsonNode cards = trash().get("cards");
    assertThat(cards).hasSize(300);
    assertThat(idsOf(cards)).containsExactlyElementsOf(expected);
    assertThat(idsOf(cards).subList(0, 3))
        .as("les trois cartes du jeu T2 sont les plus récentes")
        .containsExactly(
            T2Fixture.CARD_TRASHED,
            T2Fixture.CARD_ARCHIVED_AND_TRASHED,
            T2Fixture.CARD_TRASHED_BEFORE_LIST);
    assertThat(idsOf(cards)).doesNotHaveDuplicates();
  }

  @Test
  @DisplayName("SC-TRASH-001 — corbeille vide : retentionDays 30, lists [] et cards []")
  void emptyTrash() {
    JsonNode body = trash(eve(), T2Fixture.BOARD_B);
    assertThat(body.get("retentionDays").asInt()).isEqualTo(30);
    assertThat(body.get("lists").isArray()).isTrue();
    assertThat(body.get("lists")).isEmpty();
    assertThat(body.get("cards").isArray()).isTrue();
    assertThat(body.get("cards")).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — toute fonction de membre lit la corbeille (owner, admin, member) ; aucune donnée du tableau B")
  void membersReadTrash() {
    for (String token : List.of(owner(), admin(), member(), member2())) {
      JsonNode body = trash(token, BOARD);
      assertThat(idsOf(body.get("lists")))
          .containsExactly(T2Fixture.LIST_TRASHED, T2Fixture.LIST_TRASHED_2);
      assertThat(body.get("cards")).hasSize(3);
    }
    LotCReads.insertCard(
        T2Fixture.BOARD_B,
        T2Fixture.LIST_B_OPEN,
        3151,
        5,
        "Carte B supprimée",
        null,
        -1,
        null,
        "2026-11-26 08:00:00",
        Fixture.EVE);
    assertThat(trash().toString()).doesNotContain("Carte B supprimée");
    assertThat(idsOf(trash(eve(), T2Fixture.BOARD_B).get("cards"))).containsExactly(3151);
  }

  // ------------------------------------------------------------------ accès

  @Test
  @DisplayName(
      "SC-TRASH-001 — non-membre ≡ tableau inexistant : 404 « Tableau introuvable. », mêmes en-têtes ; autre tableau idem")
  void nonMemberIndistinguishable() {
    Response foreign = t2.trash(nonMember(), BOARD);
    assertError(foreign, 404, "Tableau introuvable.");
    assertIndistinguishable(foreign, t2.trash(nonMember(), 99_999_999), "corbeille");
    assertError(t2.trash(owner(), T2Fixture.BOARD_B), 404, "Tableau introuvable.");
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — tableau lui-même dans la corbeille : 404 « Ce tableau est dans la corbeille. » ; sans jeton : 401 ; identifiant invalide : 404 (E12)")
  void trashedBoardAnonymousBadId() {
    assertError(
        t2.trash(owner(), T2Fixture.TRASHED_BOARD), 404, "Ce tableau est dans la corbeille.");
    assertAuthError(get(null, Paths.trash(BOARD)), "JWT Token not found");
    for (String id : List.of("abc", "0", "-1", "99999999999")) {
      assertError(get(owner(), "/api/boards/" + id + "/trash"), 404, "Ressource introuvable.");
    }
  }

  @Test
  @DisplayName(
      "SC-TRASH-001 — la lecture de la corbeille n'écrit rien (aucune donnée, aucun message d'outbox)")
  void readIsSideEffectFree() {
    assertNoWrites(() -> assertStatus(t2.trash(owner(), BOARD), 200));
  }
}
