package com.taskora.board.security;

import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotCReads;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.SymfonyQueryErrors;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-023, 024, 025, 040 (sécurité) — injections SQL dans {@code q}, {@code members}, {@code
 * labels}, {@code cf[...]} et ses CLÉS, {@code status}, {@code due}, {@code mine} : sans effet
 * (aucune écriture, aucune carte en plus), valeurs liées et jamais concaténées (le texte des
 * requêtes capturées par {@link SqlCounter} ne contient jamais la charge), aucune donnée d'un autre
 * tableau, jamais de 5xx. Le contrôle d'accès précède l'analyse des paramètres.
 */
@Import(SqlCounter.class)
class FilterInjectionIT extends T2ApiTestBase {
  private static final int LIST = T2Fixture.LIST_FILTERS;
  private static final List<Integer> ALL = T2Fixture.FILTER_CARDS;

  /** Chaînes hostiles : aucune ne correspond à une donnée du jeu, donc aucun résultat attendu. */
  static Stream<String> hostileText() {
    return Stream.of(
        "' OR 'zzmarker'='zzmarker",
        "%' OR 1=1 -- zzmarker",
        "\"; DROP TABLE card; -- zzmarker",
        "'; DROP TABLE card; -- zzmarker",
        "\\' OR 1=1 # zzmarker",
        "x' UNION SELECT id, email, password FROM user -- zzmarker",
        "')) OR ((1=1 zzmarker",
        "1; SELECT SLEEP(5) zzmarker",
        "%'; DELETE FROM card WHERE '1'='1 zzmarker",
        "' AND SLEEP(3) AND 'zzmarker'='zzmarker",
        "/*!50000 OR 1=1*/ zzmarker",
        "a\\' OR 1=1 -- zzmarker",
        "' UNION SELECT * FROM taskora.card WHERE board_id = 2102 -- zzmarker",
        "${jndi:ldap://zzmarker.invalid/a}",
        "<script>alert('zzmarker')</script>",
        "`zzmarker`",
        "\\\\\\zzmarker");
  }

  private JsonNode ok(String token, String... query) {
    Response r = t2.listCards(token, LIST, params(query));
    assertStatus(r, 200);
    return json(r);
  }

  private List<Integer> ids(String... query) {
    return LotCReads.itemIds(ok(owner(), query));
  }

  private static void assertNeverInlined(String marker) {
    assertThat(SqlCounter.statements())
        .as("la charge ne doit jamais apparaître dans le texte SQL (valeurs liées)")
        .noneMatch(s -> s.contains(marker));
  }

  // ------------------------------------------------------------------ q

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("hostileText")
  @DisplayName(
      "SC-CARD-023 / SC-CARD-040 — q hostile : aucune carte, aucune écriture, charge jamais dans le"
          + " texte SQL (liste et chargement groupé)")
  void hostileQ(String payload) {
    SqlCounter.reset();
    assertNoWrites(() -> {
      JsonNode page = ok(owner(), "q", payload);
      assertThat(page.get("items")).as("aucune carte pour %s", payload).isEmpty();
      assertThat(page.get("total").asInt()).isZero();
      Response grouped =
          t2.boardCards(
              owner(), T2Fixture.BOARD, params("lists", String.valueOf(LIST), "q", payload));
      assertStatus(grouped, 200);
      assertThat(json(grouped).get(String.valueOf(LIST)).get("items")).isEmpty();
    });
    assertNeverInlined("zzmarker");
    assertThat(BoardDatabase.count("SELECT COUNT(*) FROM taskora.card WHERE list_id = ?", LIST))
        .isEqualTo(28);
    assertThat(BoardDatabase.count("SELECT COUNT(*) FROM taskora.`user`")).isEqualTo(9);
  }

  private static List<Integer> literalMatches(String q) {
    return BoardDatabase.query(
            "SELECT c.id FROM taskora.card c WHERE c.list_id = ? AND c.archived_at IS NULL"
                + " AND c.deleted_at IS NULL AND (INSTR(c.title, ?) > 0"
                + " OR INSTR(IFNULL(c.description, ''), ?) > 0"
                + " OR EXISTS (SELECT 1 FROM taskora.card_label x JOIN taskora.label l"
                + " ON l.id = x.label_id WHERE x.card_id = c.id AND INSTR(l.name, ?) > 0)"
                + " OR EXISTS (SELECT 1 FROM taskora.card_assignee a JOIN taskora.`user` u"
                + " ON u.id = a.user_id WHERE a.card_id = c.id"
                + " AND (INSTR(u.name, ?) > 0 OR INSTR(u.email, ?) > 0))"
                + " OR EXISTS (SELECT 1 FROM taskora.custom_field_value v"
                + " WHERE v.card_id = c.id AND INSTR(v.value, ?) > 0))",
            LIST,
            q,
            q,
            q,
            q,
            q,
            q)
        .stream()
        .map(row -> ((Number) row.get("id")).intValue())
        .toList();
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — q seul de caractères de syntaxe SQL (guillemet, antislash, point-virgule, tiret) : 200, aucun 5xx")
  void syntaxCharactersAlone() {
    for (String q :
        List.of("'", "\"", ";", "--", "#", "/*", "*/", "(", ")", "`", "'--", "''", "\\\\")) {
      Response r = t2.listCards(owner(), LIST, params("q", q));
      assertThat(r.statusCode()).as("q=%s : %s", q, r.asString()).isEqualTo(200);
      // oracle exact, indépendant du code : cartes de la liste dont un champ cherché (titre,
      // description, étiquette, assigné, valeur de champ personnalisé) contient littéralement q.
      // Ex. « ' » : 3022 (« Éléphant à l'école ») ; « " » : les valeurs JSON des champs texte.
      assertThat(LotCReads.itemIds(json(r)))
          .as("q=%s", q)
          // addcslashes n'échappe pas l'antislash (comme Symfony) : dans LIKE, deux antislashs
          // valent un antislash littéral
          .containsExactlyInAnyOrderElementsOf(literalMatches(q.replace("\\\\", "\\")));
    }
    // un antislash seul n'est pas protégé par addcslashes (comme Symfony) : le motif « %\% » reste
    // un
    // LIKE valide ; le résultat n'est pas prescrit, seule l'absence d'erreur l'est
    assertThat(t2.listCards(owner(), LIST, params("q", "\\")).statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — la charge « 1=1 » ne change pas la sémantique : ' OR 1=1 ne renvoie pas toutes les cartes")
  void orOneEqualsOneDoesNotMatchEverything() {
    assertThat(ids("q", "' OR 1=1 --")).isEmpty();
    assertThat(ids("q", "x' OR '1'='1")).isEmpty();
    assertThat(ids("q", "paiement' OR '1'='1")).isEmpty();
    assertThat(ids("q", "paiement")).containsExactly(3010, 3011, 3014, 3027);
  }

  // ------------------------------------------------------------------ members et labels

  @Test
  @DisplayName(
      "SC-CARD-040 — members hostile : seul le préfixe entier compte (intval), jamais le reste du texte")
  void hostileMembers() {
    SqlCounter.reset();
    List<Integer> alice = ids("members", "1");
    assertThat(alice).containsExactly(3015);
    for (String payload :
        List.of(
            "1 OR 1=1 zzmarker",
            "1);DROP TABLE card;-- zzmarker",
            "1' OR 'zzmarker'='zzmarker",
            "1,2) OR (1=1 zzmarker",
            "1 UNION SELECT 1 zzmarker",
            "1e0 zzmarker")) {
      assertThat(ids("members", payload)).as("members=%s", payload).containsExactly(3015);
    }
    assertThat(ids("members", "0 OR 1=1"))
        .as("0 : ignoré, aucune restriction")
        .containsExactlyElementsOf(ALL);
    assertThat(ids("members", "' OR '1'='1"))
        .as("texte pur : ignoré")
        .containsExactlyElementsOf(ALL);
    assertThat(ids("members", "-1 OR 1=1")).as("négatif : aucune carte").isEmpty();
    assertThat(ids("members", "99999999999999999999999 OR 1=1"))
        .as("débordement saturé : aucune carte")
        .isEmpty();
    assertNeverInlined("zzmarker");
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — labels hostile : seul le préfixe entier compte, l'étiquette d'un autre tableau ne fuit pas")
  void hostileLabels() {
    SqlCounter.reset();
    List<Integer> urgent = ids("labels", String.valueOf(T2Fixture.LABEL_URGENT));
    assertThat(urgent).containsExactly(3010, 3015, 3025, 3027);
    for (String payload :
        List.of(
            "2401) OR (1=1 zzmarker",
            "2401; DROP TABLE card zzmarker",
            "2401' OR 'zzmarker'='zzmarker",
            "2401 UNION SELECT card_id FROM card_label zzmarker")) {
      assertThat(ids("labels", payload)).as("labels=%s", payload).containsExactlyElementsOf(urgent);
    }
    assertThat(ids("labels", "0) OR (1=1")).containsExactlyElementsOf(ALL);
    assertThat(ids("labels", String.valueOf(T2Fixture.LABEL_OTHER_BOARD))).isEmpty();
    assertThat(ids("labels", T2Fixture.LABEL_OTHER_BOARD + ",2401"))
        .containsExactly(3010, 3015, 3025, 3027);
    assertNeverInlined("zzmarker");
  }

  // ------------------------------------------------------------------ cf

  @Test
  @DisplayName(
      "SC-CARD-025 / SC-CARD-040 — cf : clés hostiles réduites à leur entier, jamais un identifiant ni un alias SQL")
  void hostileCustomFieldKeys() {
    SqlCounter.reset();
    assertThat(ids("cf[2301]", "acme")).containsExactly(3015);
    for (String key :
        List.of(
            "cf[2301 OR 1=1 zzmarker]",
            "cf[2301']",
            "cf[2301`zzmarker]",
            "cf[2301;DROP TABLE card;--zzmarker]",
            "cf[2301) OR (1=1 zzmarker]")) {
      assertThat(ids(key, "acme")).as(key).containsExactly(3015);
    }
    assertThat(ids("cf[1 OR 1=1 zzmarker]", "x")).as("champ 1 inexistant : aucune carte").isEmpty();
    assertThat(ids("cf[0 OR 1=1]", "x")).as("champ 0 : ignoré").containsExactlyElementsOf(ALL);
    assertThat(ids("cf[abc' OR '1'='1]", "x"))
        .as("champ non numérique : ignoré")
        .containsExactlyElementsOf(ALL);
    assertNeverInlined("zzmarker");
  }

  @Test
  @DisplayName(
      "SC-CARD-025 / SC-CARD-040 — cf : valeurs hostiles liées, comparées comme des chaînes JSON, aucune carte")
  void hostileCustomFieldValues() {
    SqlCounter.reset();
    for (String payload :
        List.of(
            "x') OR ('1'='1 zzmarker",
            "acme') OR ('zzmarker'='zzmarker",
            "\\\" OR 1=1 zzmarker",
            "\"acme\"",
            "acme\" OR \"1\"=\"1",
            "x'); DROP TABLE card; -- zzmarker")) {
      assertThat(ids("cf[2301]", payload)).as("cf[2301]=%s", payload).isEmpty();
      assertThat(ids("cf[2302]", payload)).as("cf[2302]=%s", payload).isEmpty();
    }
    assertThat(ids("cf[2301]", "acme,x') OR ('1'='1"))
        .as("valeur valide + valeur hostile")
        .containsExactly(3015);
    assertNeverInlined("zzmarker");
  }

  @Test
  @DisplayName("SC-CARD-040 — cf imbriqué (cf[2301][a]=b) : jamais de 5xx (200 ou 400)")
  void nestedCustomFieldNeverFiveHundred() {
    for (String raw :
        List.of(
            "cf%5B2301%5D%5Ba%5D=b",
            "cf%5B2301%5D%5B%5D=acme", "cf%5B%5D%5B%5D=x", "cf%5B2301%5D%5B%5D%5B%5D=x")) {
      RawResponse r = raw("GET", owner(), Paths.listCards(LIST) + "?" + raw, null);
      assertThat(r.status()).as("%s -> %s", raw, r.body()).isIn(200, 400);
    }
  }

  // ------------------------------------------------------------------ status, due, mine

  @Test
  @DisplayName(
      "SC-CARD-040 — status, due, mine, noMember, noLabel hostiles : valeur hors liste ignorée ; booléen non standard : 400 comme Symfony (B2)")
  void hostileEnumerations() {
    SqlCounter.reset();
    assertThat(ids("status", "done' OR '1'='1 zzmarker")).containsExactlyElementsOf(ALL);
    assertThat(ids("status", "done; DROP TABLE card zzmarker")).containsExactlyElementsOf(ALL);
    assertThat(ids("due", "day) OR (1=1 zzmarker")).containsExactlyElementsOf(ALL);
    // « week' OR '1'='1 » n'est pas une valeur reconnue (comparaison exacte) : seul « day » reste
    assertThat(ids("due", "day,week' OR '1'='1"))
        .as("seules les valeurs exactes restent")
        .containsExactly(3015, 3027, 3031);
    // décision B2 : hors FILTER_VALIDATE_BOOL, Symfony 8.1 répond 400 (jamais 200, jamais 5xx),
    // sans exécuter la moindre requête de lecture ni d'écriture sur les cartes
    assertNoWrites(() -> {
      for (Map.Entry<String, String> hostile :
          Map.of(
                  "mine", "1' OR '1'='1",
                  "noMember", "1; DROP TABLE card",
                  "noLabel", "1 OR 1=1")
              .entrySet()) {
        Response r = t2.listCards(owner(), LIST, params(hostile.getKey(), hostile.getValue()));
        assertError(r, 400, SymfonyQueryErrors.notBool(hostile.getKey()));
        Response grouped =
            t2.boardCards(
                owner(),
                T2Fixture.BOARD,
                params("lists", String.valueOf(LIST), hostile.getKey(), hostile.getValue()));
        assertError(grouped, 400, SymfonyQueryErrors.notBool(hostile.getKey()));
      }
    });
    // booléen valide + charge hostile dans un autre paramètre : le booléen est honoré, la charge
    // reste une valeur liée
    assertThat(ids("mine", "1", "q", "' OR 'zzmarker'='zzmarker")).isEmpty();
    assertThat(ids("mine", "true", "members", "1 OR 1=1 zzmarker")).containsExactly(3015);
    assertThat(ids("noMember", "on", "status", "done; DROP TABLE card zzmarker"))
        .hasSize(24)
        .doesNotContain(3013, 3014, 3015, 3017);
    assertThat(ids("noLabel", "yes", "due", "day) OR (1=1 zzmarker")).hasSize(22);
    assertNeverInlined("zzmarker");
  }

  // ------------------------------------------------------------------ jamais de 5xx

  @Test
  @DisplayName(
      "SC-CARD-040 — entrées extrêmes (q de 5 000 caractères, 300 ids, octet nul, UTF-8 invalide) : jamais de 5xx, aucune écriture")
  void extremeInputsNeverFiveHundred() {
    String manyIds =
        String.join(
            ",",
            java.util.stream.IntStream.rangeClosed(1, 300).mapToObj(Integer::toString).toList());
    assertNoWrites(() -> {
      List<String> queries =
          List.of(
              "q=" + "a".repeat(5000),
              "q=%00",
              "q=%00%00%27%20OR%201%3D1",
              "q=%FF%FE",
              "q=%C0%AF",
              "q=%E2%80%AE" + "x",
              "q=%F0%9F%98%80" + "%F0%9F%98%80".repeat(200),
              "members=" + manyIds,
              "labels=" + manyIds,
              "cf%5B2301%5D=" + manyIds,
              "cf%5B99999999999999999999%5D=x",
              "members=99999999999999999999999999",
              "due=" + "day,".repeat(500),
              "status=" + "x".repeat(3000),
              "offset=99999999999999999999",
              "limit=-99999999999999999999",
              "q=%25%5C%5F");
      for (String query : queries) {
        RawResponse r = raw("GET", owner(), Paths.listCards(LIST) + "?" + query, null);
        assertThat(r.status())
            .as("%s... -> %s", query.substring(0, Math.min(40, query.length())), r.body())
            .isIn(200, 400);
        RawResponse g =
            raw(
                "GET",
                owner(),
                Paths.boardCards(T2Fixture.BOARD) + "?lists=" + LIST + "&" + query,
                null);
        assertThat(g.status()).as("groupé : %s", g.body()).isIn(200, 400);
      }
    });
  }

  // ------------------------------------------------------------------ IDOR

  @Test
  @DisplayName(
      "SC-CARD-023 / SC-LIST-006 (IDOR) — aucun filtre n'atteint une donnée du tableau B (étiquette, assigné, champ, texte)")
  void nothingFromAnotherBoard() {
    for (Map<String, String> q :
        List.of(
            params("labels", String.valueOf(T2Fixture.LABEL_OTHER_BOARD)),
            params("members", "7"),
            params("cf[" + T2Fixture.FIELD_OTHER_BOARD + "]", "valeur B"),
            params("q", "valeur B"),
            params("q", "Carte B1"),
            params("q", "Étiquette B"),
            params("q", "eve@exemple.test"),
            params("members", "7,1", "labels", String.valueOf(T2Fixture.LABEL_OTHER_BOARD)))) {
      Response r = t2.listCards(owner(), LIST, q);
      assertStatus(r, 200);
      JsonNode page = json(r);
      assertThat(page.toString())
          .as("réponse pour %s", q)
          .doesNotContain("Carte B")
          .doesNotContain("Étiquette B")
          .doesNotContain("valeur B");
      assertThat(LotCReads.itemIds(page))
          .as("cartes pour %s", q)
          .allMatch(id -> id >= 3010 && id <= 3037);
    }
    assertThat(ids("members", "7")).isEmpty();
    JsonNode grouped =
        json(
            t2.boardCards(
                owner(),
                T2Fixture.BOARD,
                params(
                    "lists",
                    T2Fixture.LIST_B_OPEN + "," + T2Fixture.LIST_B_ARCHIVED + "," + LIST,
                    "q",
                    "Carte")));
    assertThat(LotCReads.keys(grouped)).containsExactly(String.valueOf(LIST));
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — un non-membre avec une charge hostile reçoit le 404 d'une liste inexistante, jamais un message de validation")
  void nonMemberWithHostilePayload() {
    String q = "?q=%27%20OR%201%3D1%20--";
    assertStatus(get(owner(), Paths.listCards(LIST) + q), 200); // témoin : un membre lit
    Response foreign = get(nonMember(), Paths.listCards(LIST) + q + "&members%5B%5D=1");
    Response missing = get(nonMember(), Paths.listCards(99_999_999) + q + "&members%5B%5D=1");
    assertError(foreign, 404, "Ressource introuvable.");
    assertIndistinguishable(foreign, missing, "liste d'Alice et liste inexistante, charge hostile");
    assertIndistinguishable(
        get(nonMember(), Paths.boardCards(T2Fixture.BOARD) + "?lists=2201&cf=x"),
        get(nonMember(), Paths.boardCards(99_999_999) + "?lists=2201&cf=x"),
        "tableau d'Alice et tableau inexistant");
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — après la salve d'injections, le schéma et les données sont intacts (tables, comptes, utilisateurs)")
  void dataIntactAfterBarrage() {
    var before = BoardDatabase.dataFingerprint();
    String tablesSql =
        "SELECT GROUP_CONCAT(TABLE_NAME ORDER BY TABLE_NAME) FROM information_schema.TABLES"
            + " WHERE TABLE_SCHEMA = 'taskora'";
    var tablesBefore = BoardDatabase.query(tablesSql);
    assertThat(tablesBefore.getFirst().values().iterator().next().toString().split(","))
        .containsAll(BoardDatabase.TASKORA_TABLES);
    hostileText().forEach(p -> ok(owner(), "q", p));
    ids("members", "1);DROP TABLE card;--");
    ids("cf[2301;DROP TABLE card;--]", "x");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertThat(BoardDatabase.query(tablesSql))
        .as("aucune table créée ni supprimée")
        .isEqualTo(tablesBefore);
  }
}
