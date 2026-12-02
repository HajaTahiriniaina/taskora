package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.support.SymfonyQueryErrors;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * SC-CARD-040, SC-LIST-005, SC-LIST-006, SC-ARCHIVE-006, SC-ACTIVITY-003 — paramètres de requête
 * mal formés (revue T2 B2, B-ADR-14 point 3 révisé) : chaque requête est jouée sur les deux amonts
 * et doit rendre le même statut et le même corps que Symfony 8.1 (400 et message de {@code
 * InputBag}/{@code ParameterBag}), sur les quatre routes qui lisent des paramètres : {@code GET
 * /lists/{id}/cards}, {@code GET /boards/{id}/cards}, {@code GET /boards/{id}/archived} et {@code
 * GET /cards/{id}/activity}. Un paramètre qu'une route ne lit pas est ignoré par Symfony, donc par
 * board-service (200).
 *
 * <p>Le miroir ne dit pas ce que Symfony ferait d'un {@code cf[1][a]=b} (PHP convertit le tableau
 * en {@code "Array"} avec un avertissement) : ces cas sont seulement comparés d'un amont à l'autre.
 *
 * <p>Joué avec {@code -Dcompat.t2.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class QueryParametersCompatTest {
  /** Requête mal formée → message attendu de Symfony pour la route liste (qui lit tout). */
  private static final Map<String, String> MALFORMED_ON_LIST_ROUTE =
      Map.ofEntries(
          Map.entry("mine=abc", SymfonyQueryErrors.notBool("mine")),
          Map.entry("noMember=abc", SymfonyQueryErrors.notBool("noMember")),
          Map.entry("noLabel=abc", SymfonyQueryErrors.notBool("noLabel")),
          Map.entry("mine=1.5", SymfonyQueryErrors.notBool("mine")),
          Map.entry("mine=2", SymfonyQueryErrors.notBool("mine")),
          Map.entry("mine%5B%5D=1", SymfonyQueryErrors.arrayGiven("mine")),
          Map.entry("noMember%5B%5D=1", SymfonyQueryErrors.arrayGiven("noMember")),
          Map.entry("noLabel%5B%5D=1", SymfonyQueryErrors.arrayGiven("noLabel")),
          Map.entry("offset=abc", SymfonyQueryErrors.notInt("offset")),
          Map.entry("offset=1.5", SymfonyQueryErrors.notInt("offset")),
          Map.entry("offset=", SymfonyQueryErrors.notInt("offset")),
          Map.entry("offset=01", SymfonyQueryErrors.notInt("offset")),
          Map.entry("offset=99999999999999999999", SymfonyQueryErrors.notInt("offset")),
          Map.entry("offset%5B%5D=1", SymfonyQueryErrors.arrayGiven("offset")),
          Map.entry("limit=abc", SymfonyQueryErrors.notInt("limit")),
          Map.entry("limit=1.5", SymfonyQueryErrors.notInt("limit")),
          Map.entry("limit=", SymfonyQueryErrors.notInt("limit")),
          Map.entry("limit=1,2", SymfonyQueryErrors.notInt("limit")),
          Map.entry("limit%5B%5D=1", SymfonyQueryErrors.arrayGiven("limit")),
          Map.entry("q%5B%5D=x", SymfonyQueryErrors.nonScalar("q")),
          Map.entry("q%5Bk%5D=x", SymfonyQueryErrors.nonScalar("q")),
          Map.entry("members%5B%5D=1", SymfonyQueryErrors.nonScalar("members")),
          Map.entry("labels%5B%5D=1", SymfonyQueryErrors.nonScalar("labels")),
          Map.entry("due%5B%5D=day", SymfonyQueryErrors.nonScalar("due")),
          Map.entry("status%5B%5D=done", SymfonyQueryErrors.nonScalar("status")),
          Map.entry("cf=abc", SymfonyQueryErrors.CF_NOT_ARRAY),
          Map.entry("cf=", SymfonyQueryErrors.CF_NOT_ARRAY));

  /** Requêtes valides mais « inhabituelles » (FILTER_VALIDATE_INT et _BOOL) : mêmes réponses. */
  private static final List<String> LENIENT =
      List.of(
          "mine=",
          "mine=OFF",
          "mine=No",
          "mine=%20yes%20",
          "noMember=off",
          "noLabel=",
          "limit=%2B2",
          "limit=%202",
          "limit=2%20",
          "limit=-0",
          "offset=%2B1",
          "offset=-5",
          "cf%5B%5D=1",
          "cf%5B0%5D=x");

  /**
   * Non précisées par le miroir : PHP convertit {@code ["a" => "b"]} en {@code "Array"}
   * (avertissement non fatal en production).
   */
  private static final List<String> NESTED_CF =
      List.of("cf%5B1%5D%5Ba%5D=b", "cf%5B1%5D%5B%5D=b", "cf%5B1%5D%5Ba%5D%5Bz%5D=b");

  static Account alice;
  static int board;
  static int list;
  static int card;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Parametres");
    board = T2Compat.createBoard(SYMFONY, alice, "Paramètres de requête");
    list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Carte paramètres").get("id").asInt();
    T2Compat.createCard(SYMFONY, alice, list, "Seconde carte paramètres");
  }

  private static List<String> routes(String raw) {
    return List.of(
        "/api/lists/" + list + "/cards?" + raw,
        "/api/boards/" + board + "/cards?lists=" + list + "&" + raw,
        "/api/boards/" + board + "/archived?" + raw,
        "/api/cards/" + card + "/activity?" + raw);
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — paramètres mal formés des filtres et de la pagination : Symfony répond 400 avec le message de http-foundation sur la route liste ; mêmes statut et corps sur les quatre routes, des deux côtés")
  void malformedParametersSameOnBothUpstreams() {
    for (Map.Entry<String, String> e : MALFORMED_ON_LIST_ROUTE.entrySet()) {
      Response onList =
          send(SYMFONY, alice, "GET", "/api/lists/" + list + "/cards?" + e.getKey(), null);
      assertThat(onList.statusCode())
          .as("Symfony %s : %s", e.getKey(), onList.asString())
          .isEqualTo(400);
      assertThat(json(onList).get("error").asString()).as(e.getKey()).isEqualTo(e.getValue());
      for (String path : routes(e.getKey())) {
        T2Compat.assertSame(alice, "GET", path, null);
      }
    }
  }

  @Test
  @DisplayName(
      "SC-LIST-006 — lists en tableau sur la route groupée : 400 « contains a non-scalar value » chez Symfony, identique chez board-service ; ignoré par les autres routes")
  void listsArrayOnGroupedRoute() {
    String raw = "lists%5B%5D=" + list;
    Response grouped =
        send(
            SYMFONY,
            alice,
            "GET",
            "/api/boards/" + board + "/cards?lists=" + list + "&" + raw,
            null);
    assertThat(grouped.statusCode()).as(grouped.asString()).isEqualTo(400);
    assertThat(json(grouped).get("error").asString())
        .isEqualTo(SymfonyQueryErrors.nonScalar("lists"));
    for (String path : routes(raw)) {
      T2Compat.assertSame(alice, "GET", path, null);
    }
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-003 — limit et before non entiers, vides ou en tableau : mêmes 400 et messages que Symfony")
  void activityParametersSameOnBothUpstreams() {
    for (String raw :
        List.of(
            "limit=abc",
            "before=abc",
            "limit=1.5",
            "before=1.5",
            "limit=",
            "before=",
            "limit%5B%5D=1",
            "before%5B%5D=1",
            "before=01",
            "limit=1,2")) {
      String path = "/api/cards/" + card + "/activity?" + raw;
      Response s = send(SYMFONY, alice, "GET", path, null);
      assertThat(s.statusCode()).as("Symfony %s : %s", raw, s.asString()).isEqualTo(400);
      T2Compat.assertSame(alice, "GET", path, null);
    }
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 — offset non entier ou q en tableau sur les archives : mêmes 400 et messages que Symfony")
  void archivedParametersSameOnBothUpstreams() {
    for (String raw :
        List.of(
            "offset=abc", "offset=1.5", "offset=", "offset%5B%5D=1", "q%5B%5D=x", "q%5Bk%5D=x")) {
      String path = "/api/boards/" + board + "/archived?" + raw;
      Response s = send(SYMFONY, alice, "GET", path, null);
      assertThat(s.statusCode()).as("Symfony %s : %s", raw, s.asString()).isEqualTo(400);
      T2Compat.assertSame(alice, "GET", path, null);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-024 — valeurs permissives de FILTER_VALIDATE_INT et FILTER_VALIDATE_BOOL (vide, OFF, +2, espaces) : mêmes réponses des deux côtés")
  void lenientValuesSameOnBothUpstreams() {
    for (String raw : LENIENT) {
      for (String path : routes(raw)) {
        T2Compat.assertSame(alice, "GET", path, null);
      }
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-040 — cf[1][a]=b, cf[1][]=b et cf[1][a][z]=b (tableau imbriqué) : mêmes réponses des deux côtés (pas de 5xx de board-service)")
  void nestedCustomFieldValuesSameOnBothUpstreams() {
    for (String raw : NESTED_CF) {
      for (String path : routes(raw)) {
        T2Compat.assertSame(alice, "GET", path, null);
      }
    }
  }

  /**
   * Nombre de paires {@code []} derrière {@code cf[1]} : 10, 63 (dernière profondeur gardée par
   * PHP, {@code max_input_nesting_level} = 64 par défaut, non modifié par {@code
   * backend/docker/php.ini}), 64 et 65 (variable ignorée par PHP), 200 et 1 100 (B9 : jamais de 5xx
   * ni de débordement de pile).
   */
  private static final List<Integer> DEEP_PAIRS = List.of(10, 63, 64, 65, 200, 1100);

  @Test
  @DisplayName(
      "SC-CARD-040 (B9) — cf[1] suivi de 10, 63, 64, 65, 200 et 1 100 paires [] : mêmes réponses des deux côtés, jamais de 5xx (au-delà de 64 niveaux, PHP ignore la variable)")
  void deepNestedCustomFieldSameOnBothUpstreams() {
    for (int pairs : DEEP_PAIRS) {
      String raw = "cf%5B1%5D" + "%5B%5D".repeat(pairs) + "=b";
      for (String path : routes(raw)) {
        Response s = send(SYMFONY, alice, "GET", path, null);
        assertThat(s.statusCode())
            .as(
                "Symfony, %d paires, %s : %s",
                pairs, path.substring(0, path.indexOf('?')), s.asString())
            .isLessThan(500);
        T2Compat.assertSame(alice, "GET", path, null);
      }
    }
  }
}
