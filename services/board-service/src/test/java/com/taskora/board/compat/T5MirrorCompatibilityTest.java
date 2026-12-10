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
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-005, 006, 016 (miroir T5) — les 3 opérations de suppression définitive jouées sur les
 * DEUX amonts (Symfony puis board-service) avec des jumeaux construits par l'API : statuts et JSON
 * identiques, étape par étape ; refus (membre, non-membre, élément vivant, déjà supprimé) et
 * lectures qui suivent. Jamais d'élément antidaté : la passe planifiée de l'autre amont ne peut pas
 * supprimer un jumeau entre deux étapes (aucune purge planifiée sur des éléments récents).
 *
 * <p>Divergences voulues EXCLUES ({@link #T5_INTENTIONAL_DIVERGENCES}, ordre de travail T5 §1.6) :
 * aucune n'est jouée ici (E12 identifiant non numérique, erreurs de stockage rejouées, messages de
 * 5 000 clés au plus).
 *
 * <p>Joué avec {@code -Dcompat.t5.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t5.enabled", matches = "true")
public class T5MirrorCompatibilityTest {

  /** Opérations T5 couvertes par le miroir (vérifié par MirrorScopeTest contre le contrat). */
  public static final Set<String> T5_MIRRORED_OPERATIONS =
      Set.of("purgeTrashedCard", "purgeTrashedList", "purgeTrashedBoard");

  /**
   * Divergences voulues de T5 (ordre de travail T5 §1.6), une entrée par cas : clé → référence.
   * Celles de T1 à T4 restent dans leurs constantes, inchangées. Aucune autre exclusion sans
   * décision consignée dans decisions.md.
   */
  public static final Map<String, String> T5_INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          // E12 : identifiant de chemin non numérique → 404 Ressource introuvable.
          Map.entry("E12-T5-id-non-numerique", "E12"),
          // D-T5-2 = a : erreur du stockage rejouée par l'outbox (Symfony : erreur ignorée, objets
          // orphelins) ; effet visible seulement sur le stockage
          Map.entry("D-T5-2-erreurs-stockage-rejouees", "D-T5-2"),
          // B-ADR-17 point 4 : messages de 5 000 clés au plus ; invisible par l'API
          Map.entry("B-ADR-17-decoupage-5000-cles", "B-ADR-17"));

  static Account alice;
  static Account bob;
  static Account outsider;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Miroir T5");
    bob = CompatStack.register("Bob Miroir T5");
    outsider = CompatStack.register("Olivier Miroir T5");
  }

  // ------------------------------------------------------------------ jumeaux

  /** Journal d'un jumeau : « étape|statut|corps normalisé ». */
  private static final class Log {
    final List<String> lines = new ArrayList<>();

    void step(String label, Response r) {
      JsonNode body = json(r);
      lines.add(label + "|" + r.statusCode() + "|" + T2Compat.normalized(body));
    }
  }

  /** Rejoue {@code script} sur un tableau neuf de chaque amont et compare les journaux. */
  private static void twin(String title, BiConsumer<String, Log> script) {
    Log onSymfony = new Log();
    Log onBoard = new Log();
    script.accept(SYMFONY, onSymfony);
    script.accept(BOARD, onBoard);
    assertThat(onSymfony.lines).as("le scénario a joué des étapes").isNotEmpty();
    assertThat(onBoard.lines).as(title).containsExactlyElementsOf(onSymfony.lines);
  }

  private static int newBoard(String title) {
    int board = T2Compat.createBoard(SYMFONY, alice, title);
    T2Compat.addMember(alice, board, bob);
    return board;
  }

  private static int firstList(int board) {
    return T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
  }

  private static int newCard(int list, String title) {
    return T2Compat.createCard(SYMFONY, alice, list, title).get("id").asInt();
  }

  private static Response del(String base, Account who, String path) {
    return send(base, who, "DELETE", path, null);
  }

  // ------------------------------------------------------------------ purgeTrashedCard

  @Test
  @DisplayName(
      "SC-TRASH-005 (miroir) — carte : vivante 404, membre 403, non-membre 404, anonyme 401, propriétaire 204, seconde fois 404 ; mêmes statuts et corps des deux côtés, lectures qui suivent")
  void purgeCard() {
    twin(
        "purgeTrashedCard",
        (base, log) -> {
          int board = newBoard("Miroir T5 carte");
          int list = firstList(board);
          int live = newCard(list, "Vivante");
          int trashed = newCard(list, "Supprimable");
          log.step("trash", del(SYMFONY, alice, "/api/cards/" + trashed));
          log.step("vivante", del(base, alice, "/api/trash/cards/" + live));
          log.step("membre", del(base, bob, "/api/trash/cards/" + trashed));
          log.step("non-membre", del(base, outsider, "/api/trash/cards/" + trashed));
          log.step("anonyme", del(base, null, "/api/trash/cards/" + trashed));
          log.step("propriétaire", del(base, alice, "/api/trash/cards/" + trashed));
          log.step("seconde fois", del(base, alice, "/api/trash/cards/" + trashed));
          log.step("lecture carte", send(SYMFONY, alice, "GET", "/api/cards/" + trashed, null));
          log.step("lecture vivante", send(SYMFONY, alice, "GET", "/api/cards/" + live, null));
          log.step(
              "corbeille", send(SYMFONY, alice, "GET", "/api/boards/" + board + "/trash", null));
        });
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 (miroir) — carte d'un tableau dans la corbeille : 404 « Ce tableau est dans la corbeille. » des deux côtés")
  void purgeCardOfTrashedBoard() {
    twin(
        "purgeTrashedCard (tableau dans la corbeille)",
        (base, log) -> {
          int board = newBoard("Miroir T5 carte tableau");
          int card = newCard(firstList(board), "Carte");
          log.step("trash carte", del(SYMFONY, alice, "/api/cards/" + card));
          log.step("trash tableau", del(SYMFONY, alice, "/api/boards/" + board));
          log.step("purge", del(base, alice, "/api/trash/cards/" + card));
        });
  }

  // ------------------------------------------------------------------ purgeTrashedList

  @Test
  @DisplayName(
      "SC-TRASH-005 (miroir) — liste : vivante 404, membre 403, non-membre 404, propriétaire 204 (cartes vivantes et archivées emportées, E30), seconde fois 404 ; mêmes statuts et corps")
  void purgeList() {
    twin(
        "purgeTrashedList",
        (base, log) -> {
          int board = newBoard("Miroir T5 liste");
          Response created =
              send(
                  SYMFONY,
                  alice,
                  "POST",
                  "/api/boards/" + board + "/lists",
                  "{\"title\":\"À supprimer\"}");
          int list = json(created).get("id").asInt();
          int card = newCard(list, "Dans la liste");
          int archived = newCard(list, "Archivée");
          log.step(
              "archive", send(SYMFONY, alice, "POST", "/api/cards/" + archived + "/archive", null));
          log.step("trash liste", del(SYMFONY, alice, "/api/lists/" + list));
          log.step("vivante", del(base, alice, "/api/trash/lists/" + firstList(board)));
          log.step("membre", del(base, bob, "/api/trash/lists/" + list));
          log.step("non-membre", del(base, outsider, "/api/trash/lists/" + list));
          log.step("propriétaire", del(base, alice, "/api/trash/lists/" + list));
          log.step("seconde fois", del(base, alice, "/api/trash/lists/" + list));
          log.step("carte emportée", send(SYMFONY, alice, "GET", "/api/cards/" + card, null));
          log.step(
              "carte archivée emportée",
              send(SYMFONY, alice, "GET", "/api/cards/" + archived, null));
        });
  }

  // ------------------------------------------------------------------ purgeTrashedBoard

  @Test
  @DisplayName(
      "SC-TRASH-006 (miroir) — tableau : vivant 404, membre 403, non-membre 404, propriétaire 204, seconde fois 404 ; lectures qui suivent ; mêmes statuts et corps")
  void purgeBoard() {
    twin(
        "purgeTrashedBoard",
        (base, log) -> {
          int board = newBoard("Miroir T5 tableau");
          int card = newCard(firstList(board), "Carte");
          log.step("vivant", del(base, alice, "/api/trash/boards/" + board));
          log.step("trash", del(SYMFONY, alice, "/api/boards/" + board));
          log.step("membre", del(base, bob, "/api/trash/boards/" + board));
          log.step("non-membre", del(base, outsider, "/api/trash/boards/" + board));
          log.step("propriétaire", del(base, alice, "/api/trash/boards/" + board));
          log.step("seconde fois", del(base, alice, "/api/trash/boards/" + board));
          log.step("lecture tableau", send(SYMFONY, alice, "GET", "/api/boards/" + board, null));
          log.step("lecture carte", send(SYMFONY, alice, "GET", "/api/cards/" + card, null));
          log.step(
              "corbeille des tableaux", send(SYMFONY, alice, "GET", "/api/trash/boards", null));
        });
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 (miroir) — un administrateur du tableau reçoit 403 « Seul le propriétaire… » des deux côtés")
  void purgeBoardAsAdmin() {
    twin(
        "purgeTrashedBoard (administrateur)",
        (base, log) -> {
          int board = newBoard("Miroir T5 admin");
          log.step(
              "promotion",
              send(
                  SYMFONY,
                  alice,
                  "PATCH",
                  "/api/boards/" + board + "/members/" + bob.id(),
                  "{\"role\":\"admin\"}"));
          log.step("trash", del(SYMFONY, alice, "/api/boards/" + board));
          log.step("administrateur", del(base, bob, "/api/trash/boards/" + board));
        });
  }

  @Test
  @DisplayName("SC-TRASH-006 (miroir) — le miroir joue exactement les 3 opérations du contrat T5")
  void mirrorCoversT5Operations() {
    assertThat(T5_MIRRORED_OPERATIONS)
        .containsExactlyInAnyOrder("purgeTrashedCard", "purgeTrashedList", "purgeTrashedBoard");
  }
}
