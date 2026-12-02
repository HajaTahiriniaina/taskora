package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotCReads;
import com.taskora.board.support.LotCVolume;
import com.taskora.board.support.LotCVolume.Loaded;
import com.taskora.board.support.LotCVolume.Shape;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * B-ADR-8, SC-LIST-009 (côté board-service), SC-LIST-014 à volume — nombre de requêtes SQL CONSTANT
 * pour les lectures de T2, mesuré par datasource-proxy ({@link SqlCounter}) :
 *
 * <ul>
 *   <li>le nombre de requêtes d'une route est identique pour un jeu d'UN élément de chaque sorte
 *       ({@link Shape#one()}) et pour le volume F1 ({@link Shape#f1()} : 300 listes, 9 000 cartes,
 *       501 par liste, 48 activités par carte, 50 commentaires, pièces jointes et éléments de
 *       checklist sur la carte lue) ;
 *   <li>et il ne dépasse pas la borne {@code x-sql-queries.total} du contrat (lue dans le YAML).
 * </ul>
 *
 * Le volume est généré UNE fois en SQL (fabrique de tests dynamiques : le {@code @BeforeEach} de la
 * base ne rejoue pas entre deux tests dynamiques). Aucune mesure de temps (U5). Les lectures ne
 * modifient rien.
 */
@Import(SqlCounter.class)
class CardsQueryCountIT extends T2ApiTestBase {
  private record Probe(
      String operationId,
      String name,
      String smallPath,
      String bigPath,
      Consumer<JsonNode> bigCheck) {}

  private int queries(String path) {
    assertStatus(get(owner(), path), 200); // chauffe : premier appel hors mesure
    SqlCounter.reset();
    Response response = get(owner(), path);
    int count = SqlCounter.count();
    assertStatus(response, 200);
    return count;
  }

  private static String q(String... pairs) {
    return T2Requests.query(T2Requests.params(pairs));
  }

  private static String filters(Loaded v) {
    return q(
        "q",
        "Carte",
        "mine",
        "1",
        "members",
        "2,3",
        "labels",
        v.labelId(1) + "," + v.labelId(2),
        "status",
        "open",
        "due",
        "none,overdue,day,week,month",
        "cf[" + v.fieldId(1) + "]",
        "acme,globex",
        "cf[" + v.fieldId(2) + "]",
        "note");
  }

  private static String lists(Loaded v, int count) {
    return String.join(",", v.openLists(count).stream().map(String::valueOf).toList());
  }

  private long activityCursor(int cardId, int offsetFromNewest) {
    return BoardDatabase.count(
        "SELECT id FROM taskora.activity WHERE card_id = ? ORDER BY created_at DESC, id DESC LIMIT 1"
            + " OFFSET "
            + offsetFromNewest,
        cardId);
  }

  @TestFactory
  Stream<DynamicTest> readsDoNotDependOnVolume() {
    Loaded one = LotCVolume.load(Shape.one());
    Loaded f1 = LotCVolume.load(Shape.f1());
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.card WHERE board_id = ? AND archived_at IS NULL AND"
                    + " deleted_at IS NULL AND position >= 0 AND list_id <= ?",
                f1.boardId(),
                f1.openList(f1.shape().openLists())))
        .as("F1 : 9 000 cartes ouvertes dans les listes ouvertes")
        .isEqualTo(9_000);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.card WHERE list_id = ?", f1.openList(1)))
        .as("F1 : 501 cartes ouvertes + archivées + corbeille dans la première liste")
        .isGreaterThanOrEqualTo(501);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.activity WHERE card_id = ?", f1.heroCard()))
        .as("F1 : 48 activités par carte")
        .isEqualTo(48);

    int heroActivityCursor = (int) activityCursor(f1.heroCard(), 29);
    int smallActivity = (int) activityCursor(one.heroCard(), 0);

    List<Probe> probes = new ArrayList<>();
    probes.add(
        new Probe(
            "listCards",
            "page par défaut (30) d'une liste : 1 carte contre 501",
            Paths.listCards(one.openList(1)),
            Paths.listCards(f1.openList(1)),
            body -> assertThat(body.get("items")).hasSize(30)));
    probes.add(
        new Probe(
            "listCards",
            "limit=200&offset=300 : 1 carte contre 501",
            Paths.listCards(one.openList(1)) + q("limit", "200", "offset", "0"),
            Paths.listCards(f1.openList(1)) + q("limit", "200", "offset", "300"),
            body -> {
              assertThat(body.get("items")).hasSize(200);
              assertThat(body.get("total").asInt()).isEqualTo(501);
              assertThat(body.get("hasMore").asBoolean()).isTrue();
            }));
    probes.add(
        new Probe(
            "listCards",
            "tous les filtres actifs (chemin du total filtré) : 1 carte contre 501",
            Paths.listCards(one.openList(1)) + filters(one),
            Paths.listCards(f1.openList(1)) + filters(f1),
            body -> assertThat(body.get("total").asInt()).isNotNegative()));
    probes.add(
        new Probe(
            "listBoardCards",
            "1 liste d'une carte contre 20 listes (9 000 cartes au total)",
            Paths.boardCards(one.boardId()) + q("lists", lists(one, 1)),
            Paths.boardCards(f1.boardId()) + q("lists", lists(f1, 20)),
            body -> assertThat(LotCReads.keys(body)).hasSize(20)));
    probes.add(
        new Probe(
            "listBoardCards",
            "1 liste d'une carte contre 1 liste de 501 cartes",
            Paths.boardCards(one.boardId()) + q("lists", lists(one, 1)),
            Paths.boardCards(f1.boardId()) + q("lists", lists(f1, 1)),
            body ->
                assertThat(body.get(String.valueOf(f1.openList(1))).get("total").asInt())
                    .isEqualTo(501)));
    probes.add(
        new Probe(
            "listBoardCards",
            "20 listes avec tous les filtres",
            Paths.boardCards(one.boardId())
                + q("lists", lists(one, 1))
                + "&"
                + filters(one).substring(1),
            Paths.boardCards(f1.boardId())
                + q("lists", lists(f1, 20))
                + "&"
                + filters(f1).substring(1),
            body -> assertThat(LotCReads.keys(body)).hasSize(20)));
    probes.add(
        new Probe(
            "getCard",
            "fiche : 1 commentaire, 1 pièce jointe contre 50 commentaires, 50 pièces jointes, 50 éléments",
            Paths.card(one.heroCard()),
            Paths.card(f1.heroCard()),
            body -> {
              assertThat(body.get("comments")).hasSize(50);
              assertThat(body.get("attachments")).hasSize(50);
              assertThat(body.get("checklist")).hasSize(50);
              assertThat(body.get("assignees")).hasSize(4);
              assertThat(body.get("labelIds")).hasSize(5);
            }));
    probes.add(
        new Probe(
            "getCard",
            "fiche d'une carte ordinaire d'une liste de 501 cartes",
            Paths.card(one.heroCard()),
            Paths.card(f1.plainCard()),
            body -> assertThat(body.get("comments")).hasSize(1)));
    probes.add(
        new Probe(
            "getCardActivity",
            "première page : 1 entrée contre 48",
            Paths.activity(one.heroCard()),
            Paths.activity(f1.heroCard()),
            body -> {
              assertThat(body.get("items")).hasSize(30);
              assertThat(body.get("hasMore").asBoolean()).isTrue();
            }));
    probes.add(
        new Probe(
            "getCardActivity",
            "limit=100 : 1 entrée contre 48",
            Paths.activity(one.heroCard()) + q("limit", "100"),
            Paths.activity(f1.heroCard()) + q("limit", "100"),
            body -> assertThat(body.get("items")).hasSize(48)));
    probes.add(
        new Probe(
            "getCardActivity",
            "curseur before : 1 entrée contre 48",
            Paths.activity(one.heroCard()) + q("before", String.valueOf(smallActivity)),
            Paths.activity(f1.heroCard()) + q("before", String.valueOf(heroActivityCursor)),
            body -> assertThat(body.get("items")).hasSize(18)));
    probes.add(
        new Probe(
            "listArchivedCards",
            "première page : 1 carte archivée contre 600 + 400 en listes archivées",
            Paths.archivedCards(one.boardId()),
            Paths.archivedCards(f1.boardId()),
            body -> {
              assertThat(body.get("items")).hasSize(30);
              assertThat(body.get("total").asInt()).isGreaterThanOrEqualTo(600);
            }));
    probes.add(
        new Probe(
            "listArchivedCards",
            "recherche q=Archivee 1 : 1 carte contre des centaines",
            Paths.archivedCards(one.boardId()) + q("q", "Archivee 1"),
            Paths.archivedCards(f1.boardId()) + q("q", "Archivee 1"),
            body -> assertThat(body.get("total").asInt()).isPositive()));
    probes.add(
        new Probe(
            "listArchivedCards",
            "recherche par numéro #N",
            Paths.archivedCards(one.boardId()) + q("q", "#" + (1 + 1 + 1)),
            Paths.archivedCards(f1.boardId()) + q("q", "#" + (9_000 + 400 + 1)),
            body -> assertThat(body.get("items")).isNotNull()));
    probes.add(
        new Probe(
            "listArchivedLists",
            "1 liste archivée contre 40",
            Paths.archivedLists(one.boardId()),
            Paths.archivedLists(f1.boardId()),
            body -> assertThat(body).hasSize(40)));
    probes.add(
        new Probe(
            "getBoardTrash",
            "1 liste et 1 carte contre 40 listes et 300 cartes (350 supprimées)",
            Paths.trash(one.boardId()),
            Paths.trash(f1.boardId()),
            body -> {
              assertThat(body.get("lists")).hasSize(40);
              assertThat(body.get("cards")).hasSize(300);
            }));

    Stream<DynamicTest> counts =
        probes.stream()
            .map(p ->
                dynamicTest(
                    "B-ADR-8 — " + p.operationId() + " : " + p.name(),
                    () -> {
                      int bound = LotCReads.sqlTotalBound(p.operationId());
                      int small = queries(p.smallPath());
                      int big = queries(p.bigPath());
                      assertThat(big)
                          .as(
                              "%s : identique pour 1 élément (%d) et le volume F1",
                              p.operationId(), small)
                          .isEqualTo(small);
                      assertThat(big)
                          .as("%s : borne x-sql-queries.total du contrat", p.operationId())
                          .isLessThanOrEqualTo(bound);
                      p.bigCheck().accept(json(get(owner(), p.bigPath())));
                    }));

    DynamicTest nineThousandCards =
        dynamicTest(
            "SC-LIST-009 — 300 listes, 9 000 cartes : GET /boards/{id}/cards avec les 300 ids ne renvoie"
                + " que les 20 premières, en une seule requête",
            () -> {
              String path = Paths.boardCards(f1.boardId()) + q("lists", lists(f1, 300));
              int count = queries(path);
              assertThat(count).isLessThanOrEqualTo(LotCReads.sqlTotalBound("listBoardCards"));
              JsonNode body = json(get(owner(), path));
              assertThat(LotCReads.keys(body))
                  .containsExactlyElementsOf(
                      f1.openLists(20).stream().map(String::valueOf).toList());
              assertThat(body.get(String.valueOf(f1.openList(1))).get("total").asInt())
                  .isEqualTo(501);
              assertThat(body.get(String.valueOf(f1.openList(1))).get("items")).hasSize(30);
              assertThat(body.get(String.valueOf(f1.openList(1))).get("hasMore").asBoolean())
                  .isTrue();
              // les 19 autres listes : cartes réparties, total exact lu en SQL
              for (int n = 2; n <= 20; n++) {
                long expected =
                    BoardDatabase.count(
                        "SELECT COUNT(*) FROM taskora.card WHERE list_id = ? AND archived_at IS NULL"
                            + " AND deleted_at IS NULL",
                        f1.openList(n));
                assertThat(body.get(String.valueOf(f1.openList(n))).get("total").asInt())
                    .as("total de la liste %d", n)
                    .isEqualTo((int) expected);
              }
            });

    DynamicTest paginationAtVolume =
        dynamicTest(
            "SC-LIST-014 — 501 cartes en pages de 200 : union exacte, sans doublon ni trou, ordre"
                + " (position, id)",
            () -> {
              List<Integer> expected = new ArrayList<>();
              for (var row :
                  BoardDatabase.query(
                      "SELECT id FROM taskora.card WHERE list_id = ? AND archived_at IS NULL AND"
                          + " deleted_at IS NULL ORDER BY position, id",
                      f1.openList(1))) {
                expected.add(((Number) row.get("id")).intValue());
              }
              assertThat(expected).hasSize(501);
              List<Integer> seen = new ArrayList<>();
              int offset = 0;
              boolean more = true;
              while (more) {
                Response response =
                    get(
                        owner(),
                        Paths.listCards(f1.openList(1))
                            + q("offset", String.valueOf(offset), "limit", "200"));
                assertStatus(response, 200);
                JsonNode page = json(response);
                seen.addAll(LotCReads.itemIds(page));
                more = page.get("hasMore").asBoolean();
                offset += 200;
                assertThat(offset).as("pas de boucle infinie").isLessThanOrEqualTo(1_000);
              }
              Set<Integer> distinct = new LinkedHashSet<>(seen);
              assertThat(distinct).as("aucun doublon").hasSameSizeAs(seen);
              assertThat(seen).containsExactlyElementsOf(expected);
            });

    return Stream.concat(counts, Stream.of(nineThousandCards, paginationAtVolume));
  }
}
