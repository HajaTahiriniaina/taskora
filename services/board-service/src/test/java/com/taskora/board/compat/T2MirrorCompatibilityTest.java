package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.compat.T2Compat.Side;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-LIST-001 à 003, 005 à 008, SC-CARD-001, 004 à 010, 013 à 018 (sans l'échéance, voir {@link
 * DueDateCompatTest}), 030, 031, SC-ARCHIVE-001 à 007, SC-TRASH-001 à 004, 009, SC-ACTIVITY-001 à
 * 007 — miroir des 22 opérations T2 : mêmes requêtes contre Symfony et board-service sur la MÊME
 * base, statut et JSON sémantique identiques (ids et horodatages des jumeaux normalisés).
 *
 * <p>Les écritures sont jouées sur des tableaux jumeaux (un par amont, créés à l'identique) ; les
 * lectures sur un tableau commun construit par Symfony. E1 est COMPARÉ (U8-a : un non-membre reçoit
 * 404 des deux côtés).
 *
 * <p>Divergences voulues EXCLUES (ordre de travail §1.4, constante {@link
 * BoardMirrorCompatibilityTest#INTENTIONAL_DIVERGENCES}) : corps JSON non objet (U13) et
 * identifiant non numérique (E12) ; types de {@code title}, {@code description}, {@code color},
 * {@code cover}, {@code ids} (E22) ; {@code completed} non booléen (E23) ; {@code dueDate} invalide
 * (E8) ; déplacement vers la liste d'un autre tableau (E27) ; assignation d'un compte inexistant
 * (E28) ; valeur de {@code dueDate} relue et filtres {@code due=…} (E31) ; même échéance renvoyée
 * (E32). Aucun de ces cas n'est joué ici ({@code MirrorScopeTest} vérifie que les corps de {@link
 * #MIRROR_BODIES} sont des objets aux types conformes).
 *
 * <p>Joué avec {@code -Dcompat.t2.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class T2MirrorCompatibilityTest {

  /** Opérations T2 couvertes par le miroir (vérifié par MirrorScopeTest contre le contrat). */
  static final Set<String> T2_MIRRORED_OPERATIONS =
      Set.of(
          "createList",
          "reorderLists",
          "updateList",
          "trashList",
          "archiveList",
          "restoreArchivedList",
          "listCards",
          "createCard",
          "listBoardCards",
          "getCard",
          "updateCard",
          "trashCard",
          "moveCard",
          "archiveCard",
          "restoreArchivedCard",
          "toggleAssignee",
          "getCardActivity",
          "listArchivedCards",
          "listArchivedLists",
          "getBoardTrash",
          "restoreTrashedCard",
          "restoreTrashedList");

  /**
   * Corps envoyés par le miroir de T2 (vérifiés par MirrorScopeTest : objets, types conformes à E22
   * et E23). {@code %d} = identifiant substitué à l'envoi.
   */
  static final List<String> MIRROR_BODIES =
      List.of(
          "{\"title\":\"Nouvelle liste\"}",
          "{\"title\":\"  Espaces  \"}",
          "{\"title\":\"\"}",
          "{}",
          "{\"title\":\"Renommée\"}",
          "{\"color\":\"#ff0000\"}",
          "{\"color\":null}",
          "{\"ids\":[1,2,3]}",
          "{\"title\":\"Carte miroir\"}",
          "{\"title\":\"Renommée\",\"description\":\"<p>Texte <script>alert(1)</script></p>\"}",
          "{\"description\":null}",
          "{\"description\":\"<p></p>\"}",
          "{\"priority\":\"high\"}",
          "{\"priority\":\"bad\"}",
          "{\"completed\":true}",
          "{\"completed\":false}",
          "{\"cover\":\"#ec4899\"}",
          "{\"cover\":null}",
          "{\"dueDate\":null}",
          "{\"coverAttachmentId\":0}",
          "{\"labelIds\":[%d]}",
          "{\"labelIds\":[]}",
          "{\"listId\":%d,\"position\":0}",
          "{\"userId\":%d}");

  static Account alice;
  static Account bob;
  static Account outsider;
  static int sharedBoard;
  static List<Integer> sharedLists;
  static int sharedCard;
  static int sharedArchivedCard;
  static int sharedTrashedCard;
  static int sharedArchivedList;
  static int sharedTrashedList;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Miroir T2");
    bob = CompatStack.register("Bob Miroir T2");
    outsider = CompatStack.register("Olivier Miroir T2");
    sharedBoard = T2Compat.createBoard(SYMFONY, alice, "Partagé T2");
    T2Compat.addMember(alice, sharedBoard, bob);
    sharedLists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, sharedBoard));
    for (int i = 1; i <= 5; i++) {
      T2Compat.createCard(SYMFONY, alice, sharedLists.getFirst(), "Carte partagée " + i);
    }
    sharedCard =
        T2Compat.createCard(SYMFONY, alice, sharedLists.get(1), "Carte partagée détaillée")
            .get("id")
            .asInt();
    T2Compat.patchCard(
        SYMFONY, alice, sharedCard, "{\"description\":\"<p>Détail</p>\",\"priority\":\"low\"}");
    send(
        SYMFONY,
        alice,
        "POST",
        "/api/cards/" + sharedCard + "/assignees",
        "{\"userId\":" + bob.id() + "}");
    sharedArchivedCard =
        T2Compat.createCard(SYMFONY, alice, sharedLists.get(1), "Archivée partagée")
            .get("id")
            .asInt();
    send(SYMFONY, alice, "POST", "/api/cards/" + sharedArchivedCard + "/archive", null);
    sharedTrashedCard =
        T2Compat.createCard(SYMFONY, alice, sharedLists.get(1), "Corbeille partagée")
            .get("id")
            .asInt();
    send(SYMFONY, alice, "DELETE", "/api/cards/" + sharedTrashedCard, null);
    sharedArchivedList = sharedLists.get(2);
    send(SYMFONY, alice, "POST", "/api/lists/" + sharedArchivedList + "/archive", null);
    sharedTrashedList = sharedLists.get(3);
    send(SYMFONY, alice, "DELETE", "/api/lists/" + sharedTrashedList, null);
  }

  // ------------------------------------------------------------------ lectures (tableau commun)

  @Test
  @DisplayName(
      "SC-LIST-005 / 006, SC-CARD-004, SC-ARCHIVE-005, SC-TRASH-001, SC-ACTIVITY-001 — lectures T2 identiques sur le tableau commun, pour le propriétaire et le membre")
  void reads() {
    for (Account who : new Account[] {alice, bob}) {
      T2Compat.assertSame(who, "GET", "/api/lists/" + sharedLists.getFirst() + "/cards", null);
      T2Compat.assertSame(
          who, "GET", "/api/lists/" + sharedLists.getFirst() + "/cards?limit=2&offset=1", null);
      T2Compat.assertSame(who, "GET", "/api/lists/" + sharedArchivedList + "/cards", null);
      T2Compat.assertSame(
          who,
          "GET",
          "/api/boards/"
              + sharedBoard
              + "/cards?lists="
              + sharedLists.getFirst()
              + ","
              + sharedLists.get(1),
          null);
      T2Compat.assertSame(who, "GET", "/api/cards/" + sharedCard, null);
      T2Compat.assertSame(who, "GET", "/api/cards/" + sharedArchivedCard, null);
      T2Compat.assertSame(who, "GET", "/api/cards/" + sharedCard + "/activity", null);
      T2Compat.assertSame(who, "GET", "/api/boards/" + sharedBoard + "/archived", null);
      T2Compat.assertSame(who, "GET", "/api/boards/" + sharedBoard + "/archived?q=archiv", null);
      T2Compat.assertSame(who, "GET", "/api/boards/" + sharedBoard + "/archived-lists", null);
      T2Compat.assertSame(who, "GET", "/api/boards/" + sharedBoard + "/trash", null);
    }
  }

  @Test
  @DisplayName(
      "SC-LIST-008 / SC-CARD-030 / SC-ACTIVITY-007 / SC-TRASH-009 (E1, U8-a) — non-membre et inexistant : mêmes 404 des deux côtés sur chaque route T2")
  void nonMemberAndMissing() {
    String[][] routes = {
      {"POST", "/api/boards/%d/lists", "{\"title\":\"x\"}", "board"},
      {"POST", "/api/boards/%d/lists/reorder", "{\"ids\":[]}", "board"},
      {"GET", "/api/boards/%d/cards?lists=1", null, "board"},
      {"GET", "/api/boards/%d/archived", null, "board"},
      {"GET", "/api/boards/%d/archived-lists", null, "board"},
      {"GET", "/api/boards/%d/trash", null, "board"},
      {"PATCH", "/api/lists/%d", "{\"title\":\"x\"}", "list"},
      {"DELETE", "/api/lists/%d", null, "list"},
      {"POST", "/api/lists/%d/archive", null, "list"},
      {"POST", "/api/lists/%d/restore", null, "list"},
      {"GET", "/api/lists/%d/cards", null, "list"},
      {"POST", "/api/lists/%d/cards", "{\"title\":\"x\"}", "list"},
      {"GET", "/api/cards/%d", null, "card"},
      {"PATCH", "/api/cards/%d", "{\"title\":\"x\"}", "card"},
      {"DELETE", "/api/cards/%d", null, "card"},
      {"POST", "/api/cards/%d/move", "{\"listId\":1,\"position\":0}", "card"},
      {"POST", "/api/cards/%d/archive", null, "card"},
      {"POST", "/api/cards/%d/restore", null, "card"},
      {"POST", "/api/cards/%d/assignees", "{\"userId\":1}", "card"},
      {"GET", "/api/cards/%d/activity", null, "card"},
      {"POST", "/api/trash/cards/%d/restore", null, "card"},
      {"POST", "/api/trash/lists/%d/restore", null, "list"}
    };
    for (String[] r : routes) {
      int existing =
          switch (r[3]) {
            case "board" -> sharedBoard;
            case "list" -> sharedLists.getFirst();
            default -> sharedCard;
          };
      int missing = "board".equals(r[3]) ? 99_999_999 : 88_888_888;
      T2Compat.assertSame(outsider, r[0], r[1].formatted(existing), r[2]);
      T2Compat.assertSame(alice, r[0], r[1].formatted(missing), r[2]);
      T2Compat.assertSame(outsider, r[0], r[1].formatted(missing), r[2]);
    }
  }

  // ------------------------------------------------------------------ écritures (jumeaux)

  @Test
  @DisplayName(
      "SC-LIST-001 / 002 / 003 / 011, SC-ARCHIVE-003 / 004, SC-TRASH-002 / 003 — listes : création (position max + 1), titre, couleur, réordonnancement (E29), archivage répété (E7), restauration, corbeille ; jumeaux identiques")
  void listWrites() {
    int compared =
        T2Compat.twin(
            "Jumeau listes",
            alice,
            bob,
            (s, r) -> {
              List<Integer> l = s.lists();
              String b = "/api/boards/" + s.board();
              r.record("créer", post(s, alice, b + "/lists", MIRROR_BODIES.getFirst()));
              r.record("créer (trim)", post(s, bob, b + "/lists", MIRROR_BODIES.get(1)));
              r.record("créer sans titre", post(s, alice, b + "/lists", MIRROR_BODIES.get(2)));
              r.record(
                  "créer sans corps utile", post(s, alice, b + "/lists", MIRROR_BODIES.get(3)));
              r.record("créer JSON invalide", post(s, alice, b + "/lists", "pas du json"));
              r.record("tableau", get(s, alice, b));
              r.record(
                  "renommer", patch(s, alice, "/api/lists/" + l.getFirst(), MIRROR_BODIES.get(4)));
              r.record(
                  "couleur", patch(s, bob, "/api/lists/" + l.getFirst(), MIRROR_BODIES.get(5)));
              r.record(
                  "couleur effacée",
                  patch(s, bob, "/api/lists/" + l.getFirst(), MIRROR_BODIES.get(6)));
              r.record("rien", patch(s, bob, "/api/lists/" + l.getFirst(), MIRROR_BODIES.get(3)));
              r.record(
                  "titre vide", patch(s, bob, "/api/lists/" + l.getFirst(), MIRROR_BODIES.get(2)));
              r.record(
                  "réordonner",
                  post(
                      s,
                      alice,
                      b + "/lists/reorder",
                      ids(l.get(3), l.get(2), l.get(1), l.getFirst())));
              r.record("tableau réordonné", get(s, alice, b));
              r.record(
                  "réordonner première occurrence (E29)",
                  post(s, bob, b + "/lists/reorder", ids(l.get(1), l.get(1), l.get(2))));
              r.record("tableau", get(s, alice, b));
              r.record("réordonner sans ids", post(s, alice, b + "/lists/reorder", "{}"));
              r.record(
                  "réordonner ids inconnus",
                  post(s, alice, b + "/lists/reorder", ids(99_999_999, l.getFirst())));
              r.record("tableau", get(s, alice, b));
              r.record("archiver", post(s, alice, "/api/lists/" + l.get(1) + "/archive", null));
              r.record(
                  "archiver encore (E7)",
                  post(s, alice, "/api/lists/" + l.get(1) + "/archive", null));
              r.record("listes archivées", get(s, bob, b + "/archived-lists"));
              r.record(
                  "cartes d'une liste archivée", get(s, bob, "/api/lists/" + l.get(1) + "/cards"));
              r.record("restaurer", post(s, bob, "/api/lists/" + l.get(1) + "/restore", null));
              r.record(
                  "restaurer encore", post(s, bob, "/api/lists/" + l.get(1) + "/restore", null));
              r.record("tableau", get(s, alice, b));
              r.record("corbeille", delete(s, bob, "/api/lists/" + l.get(2)));
              r.record("corbeille encore", delete(s, bob, "/api/lists/" + l.get(2)));
              r.record(
                  "liste dans la corbeille", get(s, alice, "/api/lists/" + l.get(2) + "/cards"));
              r.record(
                  "renommer dans la corbeille",
                  patch(s, alice, "/api/lists/" + l.get(2), MIRROR_BODIES.get(4)));
              r.record("corbeille du tableau", get(s, alice, b + "/trash"));
              r.record(
                  "restaurer de la corbeille",
                  post(s, alice, "/api/trash/lists/" + l.get(2) + "/restore", null));
              r.record(
                  "restaurer encore de la corbeille",
                  post(s, alice, "/api/trash/lists/" + l.get(2) + "/restore", null));
              r.record("tableau", get(s, alice, b));
            });
    assertThat(compared).as("étapes de listes comparées entre les jumeaux").isGreaterThan(20);
  }

  @Test
  @DisplayName(
      "SC-CARD-001 / 005 / 006 / 007 / 009 / 010 / 013 à 018, SC-ACTIVITY-001 / 002 — cartes : création (numéro, position, historique), modification (nettoyage, priorité, achèvement, couverture, étiquettes), déplacements, assignation ; jumeaux identiques")
  void cardWrites() {
    T2Compat.twin(
        "Jumeau cartes",
        alice,
        bob,
        (s, r) -> {
          List<Integer> l = s.lists();
          String list0 = "/api/lists/" + l.getFirst() + "/cards";
          int c1 = id(r.record("créer 1", post(s, alice, list0, MIRROR_BODIES.get(8))));
          int c2 = id(r.record("créer 2 (trim)", post(s, bob, list0, "{\"title\":\"  Deux  \"}")));
          int c3 =
              id(
                  r.record(
                      "créer 3", post(s, alice, list0, "{\"title\":\"" + "é".repeat(300) + "\"}")));
          int c4 =
              id(
                  r.record(
                      "créer 4 dans la liste 2",
                      post(
                          s,
                          alice,
                          "/api/lists/" + l.get(1) + "/cards",
                          "{\"title\":\"Autre liste\"}")));
          r.record("créer sans titre", post(s, alice, list0, MIRROR_BODIES.get(2)));
          r.record("créer sans corps utile", post(s, alice, list0, MIRROR_BODIES.get(3)));
          r.record("créer JSON invalide", post(s, alice, list0, "pas du json"));
          r.record("page", get(s, alice, list0));
          r.record("page filtrée par titre", get(s, alice, list0 + "?q=deux"));
          r.recordKeyedByList(
              "pages groupées",
              get(
                  s,
                  bob,
                  "/api/boards/" + s.board() + "/cards?lists=" + l.getFirst() + "," + l.get(1)),
              l);

          String card = "/api/cards/" + c1;
          r.record("fiche", get(s, alice, card));
          r.record("titre et description nettoyée", patch(s, alice, card, MIRROR_BODIES.get(9)));
          r.record("description nulle", patch(s, alice, card, MIRROR_BODIES.get(10)));
          r.record("description vide", patch(s, alice, card, MIRROR_BODIES.get(11)));
          r.record("même titre", patch(s, alice, card, MIRROR_BODIES.get(4)));
          r.record("priorité", patch(s, bob, card, MIRROR_BODIES.get(12)));
          r.record("priorité invalide", patch(s, bob, card, MIRROR_BODIES.get(13)));
          r.record("achevée", patch(s, bob, card, MIRROR_BODIES.get(14)));
          r.record("rouverte", patch(s, bob, card, MIRROR_BODIES.get(15)));
          r.record("couleur de couverture", patch(s, alice, card, MIRROR_BODIES.get(16)));
          r.record("couverture effacée", patch(s, alice, card, MIRROR_BODIES.get(17)));
          r.record(
              "échéance retirée (sans échéance)", patch(s, alice, card, MIRROR_BODIES.get(18)));
          r.record("pièce de couverture nulle", patch(s, alice, card, MIRROR_BODIES.get(19)));
          r.record(
              "pièce de couverture inexistante",
              patch(s, alice, card, "{\"coverAttachmentId\":99999999}"));
          int label = T2Compat.labelIds(T2Compat.getBoard(s.base(), alice, s.board())).getFirst();
          r.record("étiquette", patch(s, alice, card, MIRROR_BODIES.get(20).formatted(label)));
          r.record("étiquette retirée", patch(s, alice, card, MIRROR_BODIES.get(21)));
          r.record("historique", get(s, alice, card + "/activity"));

          r.record(
              "assigner",
              post(s, alice, card + "/assignees", MIRROR_BODIES.get(23).formatted(bob.id())));
          r.record(
              "désassigner",
              post(s, alice, card + "/assignees", MIRROR_BODIES.get(23).formatted(bob.id())));
          r.record(
              "assigner un non-membre",
              post(s, alice, card + "/assignees", MIRROR_BODIES.get(23).formatted(outsider.id())));
          r.record("fiche", get(s, bob, card));

          String move = "/api/cards/" + c2 + "/move";
          r.record(
              "déplacer dans la liste",
              post(s, alice, move, "{\"listId\":" + l.getFirst() + ",\"position\":2}"));
          r.record("page", get(s, alice, list0));
          r.record(
              "déplacer vers l'autre liste",
              post(s, alice, move, MIRROR_BODIES.get(22).formatted(l.get(1))));
          r.record(
              "déplacer en bas, position trop grande",
              post(
                  s,
                  alice,
                  "/api/cards/" + c3 + "/move",
                  "{\"listId\":" + l.get(1) + ",\"position\":99}"));
          r.record("page liste 1", get(s, alice, list0));
          r.record("page liste 2", get(s, alice, "/api/lists/" + l.get(1) + "/cards"));
          r.record(
              "déplacer vers une liste inconnue",
              post(s, alice, "/api/cards/" + c4 + "/move", "{\"listId\":88888888,\"position\":0}"));
          r.record("historique du déplacement", get(s, alice, "/api/cards/" + c2 + "/activity"));
          r.record("tableau", get(s, alice, "/api/boards/" + s.board()));
        });
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-001 / 002 / 005 / 006 / 007, SC-TRASH-001 / 003 / 004 — archives et corbeille de cartes : positions, E7, restauration vers une liste archivée ou dans la corbeille, recherche ; jumeaux identiques")
  void archiveAndTrashWrites() {
    T2Compat.twin(
        "Jumeau archives",
        alice,
        bob,
        (s, r) -> {
          List<Integer> l = s.lists();
          String list0 = "/api/lists/" + l.getFirst() + "/cards";
          int[] c = new int[6];
          for (int i = 0; i < c.length; i++) {
            c[i] = id(post(s, alice, list0, "{\"title\":\"Carte " + (i + 1) + " à archiver\"}"));
          }
          r.record("archiver 2", post(s, alice, "/api/cards/" + c[1] + "/archive", null));
          r.record(
              "archiver 2 encore (E7)", post(s, alice, "/api/cards/" + c[1] + "/archive", null));
          r.record("page après archivage", get(s, alice, list0));
          r.record("fiche archivée", get(s, bob, "/api/cards/" + c[1]));
          r.record(
              "déplacer une carte archivée",
              post(
                  s,
                  alice,
                  "/api/cards/" + c[1] + "/move",
                  "{\"listId\":" + l.get(1) + ",\"position\":0}"));
          r.record("archiver 4", post(s, bob, "/api/cards/" + c[3] + "/archive", null));
          r.record("archives", get(s, alice, "/api/boards/" + s.board() + "/archived"));
          r.record(
              "archives, recherche titre",
              get(s, alice, "/api/boards/" + s.board() + "/archived?q=" + "Carte%204"));
          r.record(
              "archives, recherche numéro",
              get(s, alice, "/api/boards/" + s.board() + "/archived?q=%232"));
          r.record(
              "archives, décalage",
              get(s, alice, "/api/boards/" + s.board() + "/archived?offset=1"));
          r.record("restaurer 2", post(s, bob, "/api/cards/" + c[1] + "/restore", null));
          r.record(
              "restaurer 2 encore (E7)", post(s, bob, "/api/cards/" + c[1] + "/restore", null));
          r.record("page après restauration", get(s, alice, list0));

          // Restauration d'une carte archivée dont la liste est archivée.
          r.record(
              "archiver la liste", post(s, alice, "/api/lists/" + l.getFirst() + "/archive", null));
          r.record(
              "restaurer 4 (liste archivée)",
              post(s, alice, "/api/cards/" + c[3] + "/restore", null));
          r.record(
              "restaurer la liste",
              post(s, alice, "/api/lists/" + l.getFirst() + "/restore", null));
          r.record("restaurer 4", post(s, alice, "/api/cards/" + c[3] + "/restore", null));

          // Corbeille de cartes
          r.record("corbeille 3", delete(s, alice, "/api/cards/" + c[2]));
          // Symfony trie la corbeille par deletedAt seul (à la seconde), board-service départage
          // par
          // id : les deux suppressions doivent tomber dans deux secondes distinctes.
          awaitNextSecond();
          r.record("fiche en corbeille", get(s, alice, "/api/cards/" + c[2]));
          r.record("corbeille 3 encore", delete(s, alice, "/api/cards/" + c[2]));
          r.record(
              "modifier en corbeille", patch(s, alice, "/api/cards/" + c[2], MIRROR_BODIES.get(4)));
          r.record("corbeille 5", delete(s, bob, "/api/cards/" + c[4]));
          r.record("page après corbeille", get(s, alice, list0));
          Response trash =
              r.record(
                  "corbeille du tableau", get(s, alice, "/api/boards/" + s.board() + "/trash"));
          assertNewestFirst(json(trash).get("cards"), c[4], c[2]);
          r.record("restaurer 3", post(s, alice, "/api/trash/cards/" + c[2] + "/restore", null));
          r.record(
              "restaurer 3 encore", post(s, alice, "/api/trash/cards/" + c[2] + "/restore", null));
          r.record(
              "restaurer une carte ouverte",
              post(s, alice, "/api/trash/cards/" + c[0] + "/restore", null));
          r.record("historique 3", get(s, alice, "/api/cards/" + c[2] + "/activity"));
          r.record("page après restauration", get(s, alice, list0));

          // Carte en corbeille dont la liste part aussi en corbeille
          r.record("corbeille liste", delete(s, alice, "/api/lists/" + l.getFirst()));
          r.record(
              "restaurer 5 (liste en corbeille)",
              post(s, alice, "/api/trash/cards/" + c[4] + "/restore", null));
          r.record(
              "restaurer la liste",
              post(s, alice, "/api/trash/lists/" + l.getFirst() + "/restore", null));
          r.record("restaurer 5", post(s, alice, "/api/trash/cards/" + c[4] + "/restore", null));
          r.record("page finale", get(s, alice, list0));
          r.record("corbeille finale", get(s, alice, "/api/boards/" + s.board() + "/trash"));
        });
  }

  @Test
  @DisplayName(
      "SC-CARD-006 / 007, SC-ARCHIVE-002 — déplacement : vers une liste archivée → 400 ; vers une liste dans la corbeille du même tableau ; jumeaux identiques")
  void moveToArchivedOrTrashedList() {
    T2Compat.twin(
        "Jumeau déplacements",
        alice,
        bob,
        (s, r) -> {
          List<Integer> l = s.lists();
          int card =
              id(post(s, alice, "/api/lists/" + l.getFirst() + "/cards", MIRROR_BODIES.get(8)));
          post(s, alice, "/api/lists/" + l.get(1) + "/archive", null);
          post(s, alice, "/api/lists/" + l.get(2) + "/archive", null);
          r.record(
              "vers une liste archivée",
              post(
                  s,
                  alice,
                  "/api/cards/" + card + "/move",
                  "{\"listId\":" + l.get(1) + ",\"position\":0}"));
          delete(s, alice, "/api/lists/" + l.get(2));
          r.record(
              "vers une liste dans la corbeille",
              post(
                  s,
                  alice,
                  "/api/cards/" + card + "/move",
                  "{\"listId\":" + l.get(2) + ",\"position\":0}"));
          r.record("sans corps utile", post(s, alice, "/api/cards/" + card + "/move", "{}"));
          r.record("fiche", get(s, alice, "/api/cards/" + card));
        });
  }

  // ------------------------------------------------------------------ corbeille

  /**
   * Attend que la seconde courante soit passée (changement constaté sur l'horloge de l'hôte, que
   * les conteneurs partagent) : ce qui est écrit ensuite porte une seconde strictement postérieure.
   */
  private static void awaitNextSecond() {
    long second = Instant.now().getEpochSecond();
    await()
        .atMost(Duration.ofSeconds(5))
        .pollInterval(Duration.ofMillis(20))
        .until(() -> Instant.now().getEpochSecond() > second);
  }

  /** Deux cartes de la corbeille, secondes distinctes, la plus récente en tête. */
  private static void assertNewestFirst(JsonNode cards, int newest, int oldest) {
    assertThat(cards).hasSize(2);
    assertThat(cards.get(0).get("id").asInt()).isEqualTo(newest);
    assertThat(cards.get(1).get("id").asInt()).isEqualTo(oldest);
    assertThat(OffsetDateTime.parse(cards.get(0).get("deletedAt").asString()))
        .isAfter(OffsetDateTime.parse(cards.get(1).get("deletedAt").asString()));
  }

  // ------------------------------------------------------------------ appels

  private static Response call(Side s, Account who, String method, String path, String body) {
    return send(s.base(), who, method, path, body);
  }

  private static Response get(Side s, Account who, String path) {
    return call(s, who, "GET", path, null);
  }

  private static Response post(Side s, Account who, String path, String body) {
    return call(s, who, "POST", path, body);
  }

  private static Response patch(Side s, Account who, String path, String body) {
    return call(s, who, "PATCH", path, body);
  }

  private static Response delete(Side s, Account who, String path) {
    return call(s, who, "DELETE", path, null);
  }

  private static String ids(int... values) {
    StringBuilder sb = new StringBuilder("{\"ids\":[");
    for (int i = 0; i < values.length; i++) {
      sb.append(i == 0 ? "" : ",").append(values[i]);
    }
    return sb.append("]}").toString();
  }

  /**
   * Identifiant d'une ressource créée (la réponse est consignée par l'appelant s'il le souhaite).
   */
  private static int id(Response created) {
    JsonNode body = json(created);
    assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    return body.get("id").asInt();
  }
}
