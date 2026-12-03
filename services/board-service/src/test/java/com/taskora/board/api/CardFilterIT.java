package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotCReads;
import com.taskora.board.support.LotCReads.CardRow;
import com.taskora.board.support.LotCReads.FilterSpec;
import com.taskora.board.support.SymfonyQueryErrors;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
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
 * SC-CARD-023, 024, 025, 040 — filtres de {@code GET /lists/{id}/cards} et {@code GET
 * /boards/{id}/cards} sur la liste « En cours » (2202, 28 cartes 3010 à 3037). L'oracle est calculé
 * EN MÉMOIRE à partir des lignes de la base ({@link LotCReads.FilterSpec}), jamais à partir d'une
 * réponse de board-service ; des ensembles attendus écrits à la main (relus dans {@code
 * fixtures/board-t2.sql}) vérifient l'oracle lui-même. Les comparaisons de texte sont celles de
 * MariaDB : titres, descriptions, étiquettes, noms et e-mails en {@code utf8mb4_unicode_ci} (casse
 * et accents libres), texte JSON des valeurs de champ en {@code utf8mb4_bin} (exact, comme
 * Symfony).
 */
class CardFilterIT extends T2ApiTestBase {
  private static final int LIST = T2Fixture.LIST_FILTERS;
  private static final int ALICE = Fixture.ALICE;

  private static final List<Integer> ALL = T2Fixture.FILTER_CARDS;

  private List<CardRow> cards() {
    return LotCReads.openCards(LIST);
  }

  private JsonNode filtered(String token, FilterSpec spec) {
    Response r = t2.listCards(token, LIST, spec.toParams());
    assertStatus(r, 200);
    return json(r);
  }

  private List<Integer> ids(FilterSpec spec) {
    return LotCReads.itemIds(filtered(owner(), spec));
  }

  private List<Integer> ids(String token, String... query) {
    Response r = t2.listCards(token, LIST, params(query));
    assertStatus(r, 200);
    return LotCReads.itemIds(json(r));
  }

  // ------------------------------------------------------------------ garde de l'oracle

  static Stream<Arguments> explicitSets() {
    return Stream.of(
        Arguments.of(new FilterSpec().q("paiement"), List.of(3010, 3011, 3014, 3027)),
        Arguments.of(new FilterSpec().q("PAIEMENT"), List.of(3010, 3011, 3027)),
        Arguments.of(new FilterSpec().q("#12"), List.of(3012)),
        Arguments.of(new FilterSpec().q("12"), List.of(3012, 3013)),
        Arguments.of(new FilterSpec().q("marc@exemple"), List.of(3013, 3014)),
        Arguments.of(new FilterSpec().q("Marc"), List.of(3013, 3014)),
        Arguments.of(new FilterSpec().q("carla@exemple.test"), List.of(3014, 3017)),
        Arguments.of(new FilterSpec().q("50%"), List.of(3018)),
        Arguments.of(new FilterSpec().q("%"), List.of(3018)),
        Arguments.of(new FilterSpec().q("_"), List.of(3017, 3020)),
        Arguments.of(new FilterSpec().q("a_b"), List.of(3020)),
        Arguments.of(new FilterSpec().q("elephant"), List.of(3022)),
        Arguments.of(new FilterSpec().q("ÉLÉPHANT"), List.of(3022)),
        Arguments.of(new FilterSpec().q("cafe"), List.of(3023, 3024)),
        Arguments.of(new FilterSpec().q("café"), List.of(3023, 3024)),
        Arguments.of(new FilterSpec().q("CAFÉ"), List.of(3023, 3024)),
        Arguments.of(new FilterSpec().q("acme"), List.of(3015)),
        Arguments.of(new FilterSpec().q("globex"), List.of(3016, 3019)),
        Arguments.of(new FilterSpec().q("Globex"), List.of(3016)),
        Arguments.of(new FilterSpec().q("urgent"), List.of(3010, 3015, 3025, 3027)),
        Arguments.of(new FilterSpec().q("bug"), List.of(3015, 3020)),
        Arguments.of(new FilterSpec().q("paiement-v2"), List.of(3014)),
        Arguments.of(new FilterSpec().q("remboursement"), List.of(3014)),
        Arguments.of(new FilterSpec().q("DETAIL"), List.of(3014)),
        Arguments.of(new FilterSpec().q("opt"), List.of(3017)),
        Arguments.of(new FilterSpec().q("opt_é"), List.of()),
        Arguments.of(new FilterSpec().q("12abc"), List.of()),
        Arguments.of(new FilterSpec().q("introuvable-xyz"), List.of()),
        Arguments.of(new FilterSpec().mine(), List.of(3015)),
        Arguments.of(new FilterSpec().members(3), List.of(3014, 3017)),
        Arguments.of(new FilterSpec().members(4), List.of(3013, 3014)),
        Arguments.of(new FilterSpec().members(3, 4), List.of(3013, 3014, 3017)),
        Arguments.of(new FilterSpec().members(9999), List.of()),
        Arguments.of(new FilterSpec().labels(2401), List.of(3010, 3015, 3025, 3027)),
        Arguments.of(new FilterSpec().labels(2402), List.of(3011, 3027)),
        Arguments.of(new FilterSpec().labels(2401, 2402), List.of(3010, 3011, 3015, 3025, 3027)),
        Arguments.of(new FilterSpec().labels(2411), List.of()),
        Arguments.of(new FilterSpec().status("done"), List.of(3016, 3026)),
        Arguments.of(new FilterSpec().due("overdue"), List.of(3025, 3035, 3037)),
        Arguments.of(new FilterSpec().due("day"), List.of(3015, 3027, 3031)),
        Arguments.of(new FilterSpec().due("week"), List.of(3015, 3027, 3028, 3031, 3032, 3036)),
        Arguments.of(
            new FilterSpec().due("month"), List.of(3015, 3027, 3028, 3029, 3031, 3032, 3033, 3036)),
        Arguments.of(new FilterSpec().due("none").status("done"), List.of(3016)),
        Arguments.of(
            new FilterSpec().mine().noMember().labels(2401).status("open").due("overdue", "day"),
            List.of(3015, 3025, 3027)),
        Arguments.of(
            new FilterSpec().cf(2301, "acme", "globex").cf(2302, "true"), List.of(3015, 3016)),
        Arguments.of(new FilterSpec().cf(2301, "acme"), List.of(3015)),
        Arguments.of(new FilterSpec().cf(2301, "globex"), List.of(3016, 3019)),
        Arguments.of(new FilterSpec().cf(2301, "opt_é"), List.of(3017)),
        Arguments.of(new FilterSpec().cf(2301, "ACME"), List.of()),
        Arguments.of(new FilterSpec().cf(2302, "true"), List.of(3015, 3016, 3017)),
        Arguments.of(new FilterSpec().cf(2302, "false"), List.of()),
        Arguments.of(new FilterSpec().cf(2303, "8"), List.of()));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("explicitSets")
  @DisplayName(
      "SC-CARD-024 — garde de l'oracle : l'oracle en mémoire donne l'ensemble écrit à la main, calculé"
          + " sur les lignes de la base")
  void oracleMatchesHandWrittenSets(FilterSpec spec, List<Integer> expected) {
    assertThat(spec.expectedIds(cards(), ALICE, Fixture.NOW)).containsExactlyElementsOf(expected);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("explicitSets")
  @DisplayName(
      "SC-CARD-023 — mêmes ensembles, mêmes cartes dans le même ordre, total et hasMore exacts via"
          + " GET /lists/{id}/cards")
  void explicitFilters(FilterSpec spec, List<Integer> expected) {
    JsonNode page = filtered(owner(), spec);
    assertThat(LotCReads.itemIds(page)).containsExactlyElementsOf(expected);
    assertThat(page.get("total").asInt()).isEqualTo(expected.size());
    assertThat(page.get("hasMore").asBoolean()).isFalse();
    assertThat(page.get("offset").asInt()).isZero();
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("explicitSets")
  @DisplayName("SC-CARD-023 — le chargement groupé applique les mêmes filtres que la page de liste")
  void explicitFiltersGrouped(FilterSpec spec, List<Integer> expected) {
    Response r =
        t2.boardCards(owner(), T2Fixture.BOARD, merge(spec, "lists", String.valueOf(LIST)));
    assertStatus(r, 200);
    JsonNode body = json(r);
    assertThat(LotCReads.keys(body)).containsExactly(String.valueOf(LIST));
    assertThat(LotCReads.itemIds(body.get(String.valueOf(LIST))))
        .containsExactlyElementsOf(expected);
    assertThat(body.get(String.valueOf(LIST)).get("total").asInt()).isEqualTo(expected.size());
  }

  private static java.util.Map<String, String> merge(FilterSpec spec, String... more) {
    java.util.Map<String, String> m = new java.util.LinkedHashMap<>(params(more));
    m.putAll(spec.toParams());
    return m;
  }

  // ------------------------------------------------------------------ SC-CARD-023

  @Test
  @DisplayName(
      "SC-CARD-023 — q=paiement : titre, étiquette, valeur de champ JSON ; q=#12 et q=12 : numéro")
  void keywordSearch() {
    assertThat(ids(new FilterSpec().q("paiement"))).containsExactly(3010, 3011, 3014, 3027);
    assertThat(ids(new FilterSpec().q("#12"))).containsExactly(3012);
    assertThat(ids(new FilterSpec().q("12")))
        .as("numéro 12 et texte « 12 » (valeur 12.5)")
        .containsExactly(3012, 3013);
  }

  @Test
  @DisplayName(
      "SC-CARD-023 — q=elephant, café, CAFÉ : insensible à la casse et aux accents (collation unicode_ci)")
  void accentAndCaseInsensitive() {
    assertThat(ids(new FilterSpec().q("elephant"))).containsExactly(3022);
    assertThat(ids(new FilterSpec().q("éLÉPHANT"))).containsExactly(3022);
    assertThat(ids(new FilterSpec().q("cafe"))).containsExactly(3023, 3024);
    assertThat(ids(new FilterSpec().q("CAFÉ"))).containsExactly(3023, 3024);
    assertThat(ids(new FilterSpec().q("ecole"))).containsExactly(3022);
  }

  @Test
  @DisplayName(
      "SC-CARD-023 — la valeur de champ se cherche dans le texte JSON stocké (utf8mb4_bin) : casse"
          + " exacte, accent sous forme \\u00e9")
  void customValueSearchIsExactJsonText() {
    assertThat(ids(new FilterSpec().q("paiement"))).contains(3014);
    assertThat(ids(new FilterSpec().q("PAIEMENT"))).doesNotContain(3014).contains(3010, 3011, 3027);
    assertThat(ids(new FilterSpec().q("Globex"))).containsExactly(3016);
    assertThat(ids(new FilterSpec().q("opt_é"))).isEmpty();
    assertThat(ids(new FilterSpec().q("opt_"))).containsExactly(3017);
  }

  @Test
  @DisplayName("SC-CARD-023 — e-mail d'un assigné : q=marc@exemple, q=carla@exemple.test")
  void assigneeEmail() {
    assertThat(ids(new FilterSpec().q("marc@exemple"))).containsExactly(3013, 3014);
    assertThat(ids(new FilterSpec().q("carla@exemple.test"))).containsExactly(3014, 3017);
    assertThat(ids(new FilterSpec().q("alice@"))).containsExactly(3015);
  }

  @Test
  @DisplayName(
      "SC-CARD-023 — % et _ sont littéraux : q=50% ne trouve que « 50% », q=a_b pas « axb »")
  void wildcardsAreLiteral() {
    assertThat(ids(new FilterSpec().q("50%"))).containsExactly(3018);
    assertThat(ids(new FilterSpec().q("%"))).containsExactly(3018);
    assertThat(ids(new FilterSpec().q("a_b"))).containsExactly(3020);
    assertThat(ids(new FilterSpec().q("a%b"))).isEmpty();
    assertThat(ids(new FilterSpec().q("_"))).containsExactly(3017, 3020);
    assertThat(ids(new FilterSpec().q("%%"))).isEmpty();
  }

  @Test
  @DisplayName("SC-CARD-023 — q avec espaces autour : trimé ; q vide ou blanc : aucun filtre")
  void qTrimmedAndBlank() {
    assertThat(ids(owner(), "q", "  paiement\t")).containsExactly(3010, 3011, 3014, 3027);
    assertThat(ids(owner(), "q", "  ")).as("blanc : toutes les cartes").hasSize(28);
    assertThat(ids(owner(), "q", "")).hasSize(28);
    assertThat(ids(owner(), "q", "   ")).containsExactlyElementsOf(ALL);
  }

  @Test
  @DisplayName(
      "SC-CARD-023 — q de 300 caractères tronqué à 100 (description de 100 « k » suivis de « end »)")
  void qTruncatedTo100() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.card SET description = ? WHERE id = ?",
        "k".repeat(100) + "end",
        T2Fixture.F_GLOBEX_BLOCKING);
    String hundred = "k".repeat(100);
    assertThat(ids(owner(), "q", hundred)).containsExactly(3016);
    assertThat(ids(owner(), "q", hundred + "ZZZ"))
        .as("103 caractères : les 100 premiers « k » trouvent la carte, le reste est coupé")
        .containsExactly(3016);
    assertThat(ids(owner(), "q", "k".repeat(300))).containsExactly(3016);
    assertThat(ids(owner(), "q", "   " + hundred + "ZZ"))
        .as("trim avant la coupe")
        .containsExactly(3016);
    assertThat(ids(owner(), "q", "k".repeat(99) + "Z"))
        .as("99 caractères : pas de coupe, pas de carte")
        .isEmpty();
    assertThat(oracleFor(new FilterSpec().q(hundred))).containsExactly(3016);
  }

  private List<Integer> oracleFor(FilterSpec spec) {
    return spec.expectedIds(cards(), ALICE, Fixture.NOW);
  }

  @Test
  @DisplayName(
      "SC-CARD-023 — cartes archivées et en corbeille jamais renvoyées, même si le mot-clé les nomme")
  void archivedAndTrashedNeverReturned() {
    assertThat(LotCReads.itemIds(page(T2Fixture.LIST_TODO, "q", "archiv"))).isEmpty();
    assertThat(LotCReads.itemIds(page(T2Fixture.LIST_TODO, "q", "supprim"))).isEmpty();
    assertThat(LotCReads.itemIds(page(T2Fixture.LIST_TODO, "q", "texte"))).isEmpty();
    assertThat(LotCReads.itemIds(page(T2Fixture.LIST_TODO, "q", "Carte")))
        .containsExactlyElementsOf(T2Fixture.TODO_OPEN);
    assertThat(page(T2Fixture.LIST_TODO, "q", "Carte").get("total").asInt()).isEqualTo(5);
    assertThat(LotCReads.itemIds(page(T2Fixture.LIST_ARCHIVED, "q", "archiv")))
        .containsExactly(3310, 3311);
    assertThat(page(T2Fixture.LIST_ARCHIVED, "q", "archiv").get("total").asInt()).isEqualTo(2);
  }

  private JsonNode page(int list, String... query) {
    Response r = t2.listCards(owner(), list, params(query));
    assertStatus(r, 200);
    return json(r);
  }

  // ------------------------------------------------------------------ SC-CARD-024

  @Test
  @DisplayName(
      "SC-CARD-024 — mine=1&noMember=1&labels&status=open&due=overdue,day : (assignée à moi OU sans"
          + " membre) ET étiquette ET ouverte ET (en retard OU dans le jour)")
  void fullCombination() {
    FilterSpec spec =
        new FilterSpec()
            .mine()
            .noMember()
            .labels(T2Fixture.LABEL_URGENT)
            .status("open")
            .due("overdue", "day");
    assertThat(ids(spec)).containsExactly(3015, 3025, 3027);
    assertThat(ids(spec)).containsExactlyElementsOf(oracleFor(spec));
  }

  @ParameterizedTest(name = "[{index}] mine={0}")
  @ValueSource(strings = {"1", "true", "TRUE", "on", "On", "yes", "YES"})
  @DisplayName(
      "SC-CARD-024 — booléens vrais de getBoolean : mine, noMember, noLabel (1, true, on, yes, casse libre)")
  void truthyBooleans(String value) {
    assertThat(ids(owner(), "mine", value)).containsExactly(3015);
    assertThat(ids(owner(), "noMember", value)).hasSize(24).doesNotContain(3013, 3014, 3015, 3017);
    assertThat(ids(owner(), "noLabel", value))
        .hasSize(22)
        .doesNotContain(3010, 3011, 3015, 3020, 3025, 3027);
  }

  @ParameterizedTest(name = "[{index}] mine={0}")
  @ValueSource(strings = {"0", "false", "FALSE", "off", "OFF", "no", "No", ""})
  @DisplayName("SC-CARD-024 — booléens faux de getBoolean (0, false, off, no, vide) : aucun filtre")
  void falsyBooleans(String value) {
    assertThat(ids(owner(), "mine", value, "noMember", value, "noLabel", value))
        .containsExactlyElementsOf(ALL);
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — mine désigne l'appelant : Alice voit 3015, Carla (jeton Symfony) voit 3014 et 3017")
  void mineIsTheCaller() {
    assertThat(ids(owner(), "mine", "1")).containsExactly(3015);
    assertThat(ids(member(), "mine", "1")).containsExactly(3014, 3017);
    assertThat(ids(member2(), "mine", "1")).containsExactly(3013, 3014);
    assertThat(ids(admin(), "mine", "1")).isEmpty();
  }

  @Test
  @DisplayName("SC-CARD-024 — members : intval (3abc → 3), 0 et texte ignorés, OU entre membres")
  void membersParsing() {
    assertThat(ids(owner(), "members", "3,4")).containsExactly(3013, 3014, 3017);
    assertThat(ids(owner(), "members", "3abc")).containsExactly(3014, 3017);
    assertThat(ids(owner(), "members", "03")).containsExactly(3014, 3017);
    assertThat(ids(owner(), "members", "0")).containsExactlyElementsOf(ALL);
    assertThat(ids(owner(), "members", "abc,,0")).containsExactlyElementsOf(ALL);
    assertThat(ids(owner(), "members", "9999")).isEmpty();
    assertThat(ids(owner(), "members", "-3")).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — mine OU noMember OU members dans la section assignés ; OU noLabel OU labels")
  void sectionsAreOr() {
    assertThat(ids(new FilterSpec().mine().members(3))).containsExactly(3014, 3015, 3017);
    assertThat(ids(new FilterSpec().noLabel().labels(2403))).hasSize(24).contains(3015, 3020);
    FilterSpec both = new FilterSpec().noMember().labels(2401);
    assertThat(ids(both)).containsExactlyElementsOf(oracleFor(both));
    assertThat(ids(new FilterSpec().noLabel().labels(2411)))
        .as("étiquette d'un autre tableau seule")
        .hasSize(22);
  }

  @Test
  @DisplayName("SC-CARD-024 — status=done ou open ; autre valeur (DONE, closed, vide) ignorée")
  void statusFilter() {
    assertThat(ids(owner(), "status", "done")).containsExactly(3016, 3026);
    assertThat(ids(owner(), "status", "open")).hasSize(26).doesNotContain(3016, 3026);
    for (String ignored : List.of("DONE", "Open", "closed", "", "done,open")) {
      assertThat(ids(owner(), "status", ignored))
          .as("status=%s", ignored)
          .containsExactlyElementsOf(ALL);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — due : en retard (non achevée), dans le jour, la semaine, le mois, bornes comprises"
          + " à gauche, exclues à droite (maintenant en UTC)")
  void dueBuckets() {
    assertThat(ids(owner(), "due", "overdue")).containsExactly(3025, 3035, 3037);
    assertThat(ids(owner(), "due", "day")).containsExactly(3015, 3027, 3031);
    assertThat(ids(owner(), "due", "week")).containsExactly(3015, 3027, 3028, 3031, 3032, 3036);
    assertThat(ids(owner(), "due", "month"))
        .containsExactly(3015, 3027, 3028, 3029, 3031, 3032, 3033, 3036);
    assertThat(ids(owner(), "due", "none")).hasSize(14);
    assertThat(ids(owner(), "due", "none,overdue")).hasSize(17).contains(3025, 3035, 3037);
    assertThat(ids(owner(), "due", "overdue,day"))
        .containsExactly(3015, 3025, 3027, 3031, 3035, 3037);
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — due : bornes exactes (maintenant incluse, +1 j / +7 j / +30 j exclues, −1 s en retard)")
  void dueBoundaries() {
    assertThat(ids(owner(), "due", "day"))
        .contains(T2Fixture.F_DUE_EDGE_NOW)
        .doesNotContain(T2Fixture.F_DUE_EDGE_PLUS_1D);
    assertThat(ids(owner(), "due", "week"))
        .contains(T2Fixture.F_DUE_EDGE_PLUS_1D)
        .doesNotContain(T2Fixture.F_DUE_EDGE_PLUS_7D);
    assertThat(ids(owner(), "due", "month"))
        .contains(T2Fixture.F_DUE_EDGE_PLUS_7D)
        .doesNotContain(T2Fixture.F_DUE_EDGE_PLUS_30D);
    assertThat(ids(owner(), "due", "overdue"))
        .contains(T2Fixture.F_DUE_MINUS_1S)
        .doesNotContain(T2Fixture.F_DUE_EDGE_NOW);
    assertThat(ids(owner(), "due", "overdue,day,week,month"))
        .as("les 30 jours + 1 seconde au-delà et la carte achevée en retard sont absentes")
        .doesNotContain(
            T2Fixture.F_DUE_EDGE_PLUS_30D, T2Fixture.F_DUE_BEYOND, T2Fixture.F_DUE_PAST_DONE);
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — due : seules none, overdue, day, week, month comptent (casse exacte), les autres sont ignorées")
  void dueValuesOutsideTheListIgnored() {
    assertThat(ids(owner(), "due", "year")).containsExactlyElementsOf(ALL);
    assertThat(ids(owner(), "due", "Day,WEEK")).containsExactlyElementsOf(ALL);
    assertThat(ids(owner(), "due", "day,tomorrow")).containsExactly(3015, 3027, 3031);
    assertThat(ids(owner(), "due", "day,day")).containsExactly(3015, 3027, 3031);
    assertThat(ids(owner(), "due", ",,")).containsExactlyElementsOf(ALL);
  }

  @Test
  @DisplayName(
      "SC-CARD-024 / E31 — échéance écrite par Symfony (UTC) : maintenant lu en UTC, pas à l'heure de Paris")
  void dueUsesUtcNow() {
    // NOW = 10:00Z (11:00 à Paris). 10:30 UTC est dans le futur ; lu comme 10:30 Paris, ce serait
    // le passé.
    T2Fixture.setDueRelative(T2Fixture.F_TITLE_PAIEMENT, Fixture.NOW, Duration.ofMinutes(30));
    assertThat(ids(owner(), "due", "day")).contains(T2Fixture.F_TITLE_PAIEMENT);
    assertThat(ids(owner(), "due", "overdue")).doesNotContain(T2Fixture.F_TITLE_PAIEMENT);
    T2Fixture.setDueRelative(T2Fixture.F_LABEL_PAIEMENT, Fixture.NOW, Duration.ofMinutes(-30));
    assertThat(ids(owner(), "due", "overdue")).contains(T2Fixture.F_LABEL_PAIEMENT);
    assertThat(ids(owner(), "due", "day")).doesNotContain(T2Fixture.F_LABEL_PAIEMENT);
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — l'horloge pilote les échéances : en été (Paris +02:00), 3037 est dans le jour, pas en retard")
  void dueFollowsInjectedClockInSummer() {
    Instant summerNoon = Instant.parse("2026-07-01T14:00:00Z");
    CLOCK.set(summerNoon);
    FilterSpec day = new FilterSpec().due("day");
    FilterSpec overdue = new FilterSpec().due("overdue");
    List<Integer> expectedDay = day.expectedIds(cards(), ALICE, summerNoon);
    List<Integer> expectedOverdue = overdue.expectedIds(cards(), ALICE, summerNoon);
    assertThat(expectedDay).contains(T2Fixture.F_DUE_SUMMER);
    assertThat(expectedOverdue).doesNotContain(T2Fixture.F_DUE_SUMMER);
    assertThat(ids(day)).containsExactlyElementsOf(expectedDay);
    assertThat(ids(overdue)).containsExactlyElementsOf(expectedOverdue);
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — une page partielle garde le total filtré : due=none, limit=3, quatre pages")
  void totalOfFilteredPartialPage() {
    FilterSpec spec = new FilterSpec().due("none");
    List<Integer> expected = oracleFor(spec);
    assertThat(expected).hasSize(14);
    List<Integer> seen = new ArrayList<>();
    for (int offset = 0; offset < expected.size(); offset += 3) {
      Response r =
          t2.listCards(owner(), LIST, merge(spec, "offset", String.valueOf(offset), "limit", "3"));
      assertStatus(r, 200);
      JsonNode page = json(r);
      assertThat(page.get("total").asInt()).isEqualTo(14);
      assertThat(page.get("hasMore").asBoolean()).isEqualTo(offset + page.get("items").size() < 14);
      seen.addAll(LotCReads.itemIds(page));
    }
    assertThat(seen).containsExactlyElementsOf(expected);
  }

  // ------------------------------------------------------------------ oracle sur combinaisons

  static Stream<Arguments> randomCombinations() {
    Random random = new Random(20261202L);
    String[] words = {
      "paiement",
      "Paiement",
      "12",
      "#12",
      "marc@exemple",
      "carla",
      "a_b",
      "50%",
      "%",
      "_",
      "elephant",
      "café",
      "acme",
      "Urgent",
      "bug",
      "client",
      "v2",
      "Carte",
      "e",
      "1"
    };
    int[][] memberSets = {{3}, {4}, {3, 4}, {1}, {9999}, {1, 3}};
    int[][] labelSets = {{2401}, {2402}, {2403}, {2401, 2403}, {2411}, {2402, 2403}};
    String[][] dueSets = {
      {"none"}, {"overdue"}, {"day"}, {"week"}, {"month"}, {"overdue", "day"}, {"none", "month"}
    };
    List<Arguments> out = new ArrayList<>();
    for (int i = 0; i < 80; i++) {
      FilterSpec s = new FilterSpec();
      if (random.nextInt(100) < 35) {
        s.q(words[random.nextInt(words.length)]);
      }
      if (random.nextInt(100) < 20) {
        s.mine();
      }
      if (random.nextInt(100) < 20) {
        s.noMember();
      }
      if (random.nextInt(100) < 25) {
        s.members(
            IntStream.of(memberSets[random.nextInt(memberSets.length)])
                .boxed()
                .toArray(Integer[]::new));
      }
      if (random.nextInt(100) < 20) {
        s.noLabel();
      }
      if (random.nextInt(100) < 25) {
        s.labels(
            IntStream.of(labelSets[random.nextInt(labelSets.length)])
                .boxed()
                .toArray(Integer[]::new));
      }
      if (random.nextInt(100) < 25) {
        s.status(random.nextBoolean() ? "done" : "open");
      }
      if (random.nextInt(100) < 30) {
        s.due(dueSets[random.nextInt(dueSets.length)]);
      }
      if (random.nextInt(100) < 20) {
        s.cf(
            2301,
            random.nextBoolean()
                ? new String[] {"acme", "globex"}
                : new String[] {"opt_é", "acme"});
      }
      if (random.nextInt(100) < 15) {
        s.cf(2302, "true");
      }
      out.add(Arguments.of(s));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("randomCombinations")
  @DisplayName(
      "SC-CARD-024 — combinaisons (OU dans une section, ET entre sections) : cartes, ordre, total et"
          + " hasMore égaux à l'oracle calculé en mémoire, pour la page de liste et le chargement groupé")
  void combinationsMatchOracle(FilterSpec spec) {
    List<Integer> expected = oracleFor(spec);
    JsonNode page = filtered(owner(), spec);
    assertThat(LotCReads.itemIds(page))
        .as("cartes de %s", spec)
        .containsExactlyElementsOf(expected);
    assertThat(page.get("total").asInt()).isEqualTo(expected.size());
    assertThat(page.get("hasMore").asBoolean()).isFalse();

    Response grouped =
        t2.boardCards(owner(), T2Fixture.BOARD, merge(spec, "lists", String.valueOf(LIST)));
    assertStatus(grouped, 200);
    assertThat(json(grouped).get(String.valueOf(LIST))).isEqualTo(page);
  }

  // ------------------------------------------------------------------ SC-CARD-025

  @Test
  @DisplayName(
      "SC-CARD-025 — cf[Client]=acme,globex&cf[Bloquant]=true : (ACME OU Globex) ET bloquantes")
  void customFieldsCombination() {
    assertThat(ids(owner(), "cf[2301]", "acme,globex", "cf[2302]", "true"))
        .containsExactly(3015, 3016);
    assertThat(ids(owner(), "cf[2301]", "globex")).containsExactly(3016, 3019);
    assertThat(ids(owner(), "cf[2301]", "globex", "cf[2302]", "true")).containsExactly(3016);
    assertThat(ids(owner(), "cf[2302]", "true")).containsExactly(3015, 3016, 3017);
  }

  @Test
  @DisplayName(
      "SC-CARD-025 — option avec accent : cf[Client]=opt_é comparé au JSON encodé par PHP (\"opt_\\u00e9\")")
  void customFieldAccentOption() {
    assertThat(ids(owner(), "cf[2301]", "opt_é")).containsExactly(3017);
    assertThat(ids(owner(), "cf[2301]", "opt_é,acme")).containsExactly(3015, 3017);
  }

  @Test
  @DisplayName(
      "SC-CARD-025 — comparaison exacte : casse différente, false, nombre ne correspondent pas (comme Symfony)")
  void customFieldExactComparison() {
    assertThat(ids(owner(), "cf[2301]", "ACME")).isEmpty();
    assertThat(ids(owner(), "cf[2301]", "acm")).isEmpty();
    assertThat(ids(owner(), "cf[2302]", "false"))
        .as("« false » est encodé \"false\" (chaîne), valeur stockée false")
        .isEmpty();
    assertThat(ids(owner(), "cf[2303]", "8"))
        .as("« 8 » est encodé \"8\", valeur stockée 8")
        .isEmpty();
    assertThat(ids(owner(), "cf[2301]", "acme, globex"))
        .as("pas de trim : \" globex\" ne correspond pas")
        .containsExactly(3015);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(
      strings = {
        "cf%5B0%5D=x",
        "cf%5Babc%5D=x",
        "cf%5B-1%5D=x",
        "cf%5B2301%5D=",
        "cf%5B2301%5D=,,",
        "cf%5B%5D=x",
        "cf%5B%20%5D=x"
      })
  @DisplayName(
      "SC-CARD-025 — cf[0], cf[abc], clé négative, valeurs vides : champ ignoré, aucune restriction")
  void customFieldIgnored(String raw) {
    Response r = get(owner(), Paths.listCards(LIST) + "?" + raw);
    assertStatus(r, 200);
    assertThat(LotCReads.itemIds(json(r))).containsExactlyElementsOf(ALL);
  }

  @Test
  @DisplayName("SC-CARD-025 — un champ valide et un champ ignoré : seul le valide filtre")
  void customFieldValidAndIgnored() {
    assertThat(ids(owner(), "cf[2301]", "acme", "cf[0]", "zzz", "cf[abc]", "zzz"))
        .containsExactly(3015);
  }

  @Test
  @DisplayName("SC-CARD-025 — clé convertie par intval : cf[2301abc] vaut le champ 2301")
  void customFieldKeyIntval() {
    assertThat(ids(owner(), "cf[2301abc]", "acme")).containsExactly(3015);
  }

  @Test
  @DisplayName("SC-CARD-025 — plus de 50 valeurs : les 50 premières seulement (la 51e est ignorée)")
  void customFieldFiftyValuesMax() {
    String fillers49 =
        String.join(",", IntStream.rangeClosed(1, 49).mapToObj(i -> "v" + i).toList());
    String fillers50 = fillers49 + ",v50";
    assertThat(ids(owner(), "cf[2301]", fillers49 + ",acme"))
        .as("acme en 50e position")
        .containsExactly(3015);
    assertThat(ids(owner(), "cf[2301]", fillers50 + ",acme"))
        .as("acme en 51e position : coupée")
        .isEmpty();
    assertThat(ids(owner(), "cf[2301]", "acme," + fillers50))
        .as("acme en tête, 51 valeurs")
        .containsExactly(3015);
    assertThat(ids(owner(), "cf[2301]", ",," + fillers49 + ",,acme"))
        .as("vides retirées avant la coupe")
        .containsExactly(3015);
  }

  @Test
  @DisplayName("SC-CARD-025 — champ d'un autre tableau : aucune carte, aucune fuite")
  void customFieldOfOtherBoard() {
    assertThat(ids(owner(), "cf[" + T2Fixture.FIELD_OTHER_BOARD + "]", "valeur B")).isEmpty();
    assertThat(ids(owner(), "q", "valeur B")).isEmpty();
  }

  // ------------------------------------------------------------------ SC-CARD-040 : paramètres mal
  // formés

  /**
   * Paramètre mal formé, message de Symfony 8.1 sur la liste, puis sur la route groupée ({@code
   * null} : paramètre que la route groupée ne lit pas, Symfony l'ignore : 200).
   */
  static Stream<Arguments> malformedQueries() {
    return Stream.of(
        Arguments.of(
            "q%5B%5D=a", SymfonyQueryErrors.nonScalar("q"), SymfonyQueryErrors.nonScalar("q")),
        Arguments.of(
            "q%5Bk%5D=a", SymfonyQueryErrors.nonScalar("q"), SymfonyQueryErrors.nonScalar("q")),
        Arguments.of(
            "mine%5B%5D=1",
            SymfonyQueryErrors.arrayGiven("mine"), SymfonyQueryErrors.arrayGiven("mine")),
        Arguments.of(
            "noMember%5B%5D=1",
            SymfonyQueryErrors.arrayGiven("noMember"), SymfonyQueryErrors.arrayGiven("noMember")),
        Arguments.of(
            "members%5B%5D=1",
            SymfonyQueryErrors.nonScalar("members"), SymfonyQueryErrors.nonScalar("members")),
        Arguments.of(
            "members%5B0%5D=1",
            SymfonyQueryErrors.nonScalar("members"), SymfonyQueryErrors.nonScalar("members")),
        Arguments.of(
            "noLabel%5B%5D=1",
            SymfonyQueryErrors.arrayGiven("noLabel"), SymfonyQueryErrors.arrayGiven("noLabel")),
        Arguments.of(
            "labels%5B%5D=1",
            SymfonyQueryErrors.nonScalar("labels"), SymfonyQueryErrors.nonScalar("labels")),
        Arguments.of(
            "status%5B%5D=done",
            SymfonyQueryErrors.nonScalar("status"), SymfonyQueryErrors.nonScalar("status")),
        Arguments.of(
            "due%5B%5D=day",
            SymfonyQueryErrors.nonScalar("due"), SymfonyQueryErrors.nonScalar("due")),
        Arguments.of("cf=x", SymfonyQueryErrors.CF_NOT_ARRAY, SymfonyQueryErrors.CF_NOT_ARRAY),
        Arguments.of("cf=", SymfonyQueryErrors.CF_NOT_ARRAY, SymfonyQueryErrors.CF_NOT_ARRAY),
        Arguments.of(
            "mine=abc", SymfonyQueryErrors.notBool("mine"), SymfonyQueryErrors.notBool("mine")),
        Arguments.of(
            "noMember=2",
            SymfonyQueryErrors.notBool("noMember"),
            SymfonyQueryErrors.notBool("noMember")),
        Arguments.of(
            "noLabel=banana",
            SymfonyQueryErrors.notBool("noLabel"),
            SymfonyQueryErrors.notBool("noLabel")),
        Arguments.of("offset%5B%5D=1", SymfonyQueryErrors.arrayGiven("offset"), null),
        Arguments.of("offset=abc", SymfonyQueryErrors.notInt("offset"), null),
        Arguments.of("offset=", SymfonyQueryErrors.notInt("offset"), null),
        Arguments.of(
            "limit%5B%5D=1",
            SymfonyQueryErrors.arrayGiven("limit"), SymfonyQueryErrors.arrayGiven("limit")),
        Arguments.of(
            "limit=abc", SymfonyQueryErrors.notInt("limit"), SymfonyQueryErrors.notInt("limit")));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("malformedQueries")
  @DisplayName(
      "SC-CARD-040 — paramètre mal formé : 400 et message exact de Symfony 8.1 (liste et route groupée), jamais de 5xx ; offset est ignoré par la route groupée (BoardController::cards)")
  void malformedParameters(String raw, String listMessage, String groupedMessage) {
    assertError(get(owner(), Paths.listCards(LIST) + "?" + raw), 400, listMessage);
    Response grouped =
        get(owner(), Paths.boardCards(T2Fixture.BOARD) + "?lists=" + LIST + "&" + raw);
    if (groupedMessage == null) {
      assertStatus(grouped, 200);
    } else {
      assertError(grouped, 400, groupedMessage);
    }
  }

  @Test
  @DisplayName("SC-CARD-040 — un tableau étranger au filtre (foo[]=1) est ignoré, pas une erreur")
  void foreignArrayParameterIgnored() {
    Response r = get(owner(), Paths.listCards(LIST) + "?foo%5B%5D=1&zzz=2");
    assertStatus(r, 200);
    assertThat(LotCReads.itemIds(json(r))).containsExactlyElementsOf(ALL);
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — paramètre répété (q=a&q=paiement) : la dernière valeur l'emporte, comme PHP")
  void repeatedParameterLastWins() {
    Response r = get(owner(), Paths.listCards(LIST) + "?q=zzz-introuvable&q=paiement");
    assertStatus(r, 200);
    assertThat(LotCReads.itemIds(json(r))).containsExactly(3010, 3011, 3014, 3027);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(
      strings = {"cf%5B2301%5D%5Ba%5D=b", "cf%5B2301%5D%5B%5D=b", "cf%5B2301%5D%5Ba%5D%5Bz%5D=b"})
  @DisplayName(
      "SC-CARD-040 (B7, B-ADR-14 point 14) — cf imbriqué sur un champ existant (cf[2301][a]=b, cf[2301][]=b, cf[2301][a][z]=b) : 200, comme Symfony (le tableau devient la chaîne « Array », valeur de filtre sans correspondance) : total 0 et aucune carte, route liste et route groupée")
  void nestedCustomFieldValueBehavesLikeSymfony(String raw) {
    Response list = get(owner(), Paths.listCards(LIST) + "?" + raw);
    assertStatus(list, 200);
    assertThat(json(list).get("total").asInt()).as("total de la liste").isZero();
    assertThat(LotCReads.itemIds(json(list))).as("aucune carte").isEmpty();

    Response grouped =
        get(owner(), Paths.boardCards(T2Fixture.BOARD) + "?lists=" + LIST + "&" + raw);
    assertStatus(grouped, 200);
    JsonNode page = json(grouped).get(String.valueOf(LIST));
    assertThat(page.get("total").asInt()).as("total de la route groupée").isZero();
    assertThat(LotCReads.itemIds(page)).as("aucune carte (groupée)").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — les filtres ne modifient aucune donnée (aucune écriture, aucun message d'outbox)")
  void filtersAreReadOnly() {
    assertNoWrites(() -> {
      for (FilterSpec s :
          List.of(
              new FilterSpec().q("paiement"),
              new FilterSpec().mine().noMember().due("overdue"),
              new FilterSpec().cf(2301, "acme"))) {
        assertStatus(t2.listCards(owner(), LIST, s.toParams()), 200);
      }
      assertStatus(get(owner(), Paths.listCards(LIST) + "?offset=abc"), 400);
    });
  }
}
