package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotCReads;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-040 (revue T2 boucle 3, B9 ; B-ADR-14 points 14 et 17) — paramètre {@code cf[<id>]} suivi
 * de {@code N} paires {@code []} : jamais de 5xx, et exactement le comportement de Symfony.
 *
 * <p>Attendu de Symfony (image {@code dunglas/frankenphp:1-php8.4-alpine} de {@code
 * backend/Dockerfile}, {@code backend/docker/php.ini} ne fixe pas {@code max_input_nesting_level},
 * donc <b>64</b>, valeur par défaut de PHP ; relevé avec {@code $_GET} sous {@code php -S} et avec
 * {@code parse_str}, PHP 8.4.28) : une variable de requête dont le nom compte <b>plus de 64 niveaux
 * de crochets</b> est <b>ignorée</b> (avertissement « Input variable nesting level exceeded 64 »,
 * variable absente de {@code $_GET}). {@code cf[1]} suivi de {@code N} paires {@code []} compte
 * {@code N + 1} niveaux : présent jusqu'à {@code N = 63}, absent à partir de {@code N = 64}.
 *
 * <ul>
 *   <li>présent (N ≤ 63) : tableau imbriqué, converti en chaîne « Array » (valeur de filtre sans
 *       correspondance) : total 0 et aucune carte ;
 *   <li>ignoré (N ≥ 64) : comme si {@code cf} n'avait pas été envoyé : toutes les cartes de la
 *       liste.
 * </ul>
 *
 * Joué sur {@code GET /lists/{id}/cards} et {@code GET /boards/{id}/cards}. La parité des deux
 * amonts est jouée par {@code QueryParametersCompatTest}.
 */
class CardFilterDeepNestingIT extends T2ApiTestBase {
  private static final int LIST = T2Fixture.LIST_FILTERS;
  private static final List<Integer> ALL = T2Fixture.FILTER_CARDS;

  /** Plus grand nombre de paires {@code []} que PHP accepte derrière {@code cf[<id>]}. */
  private static final int MAX_PAIRS_KEPT = 63;

  private static String deepQuery(int pairs) {
    return "cf%5B2301%5D" + "%5B%5D".repeat(pairs) + "=b";
  }

  @ParameterizedTest(name = "[{index}] cf[2301] + {0} paires []")
  @ValueSource(ints = {1, 10, 62, 63, 64, 65, 100, 200, 500, 1100})
  @DisplayName(
      "SC-CARD-040 (B9) — cf[id] suivi de 1…1100 paires [] : 200 (jamais de 5xx) sur la liste et sur la route groupée ; au plus 63 paires (64 niveaux) : tableau « Array », aucune carte ; au-delà : paramètre ignoré (max_input_nesting_level = 64 de PHP), toutes les cartes")
  void deepNestedCustomFieldFollowsPhpNestingLimit(int pairs) {
    String raw = deepQuery(pairs);
    boolean kept = pairs <= MAX_PAIRS_KEPT;

    Response list = get(owner(), Paths.listCards(LIST) + "?" + raw);
    assertThat(list.statusCode()).as("statut, liste : %s", abbreviated(list)).isEqualTo(200);
    JsonNode listBody = json(list);
    assertThat(LotCReads.itemIds(listBody))
        .as("cartes de la liste (%s)", kept ? "filtre « Array »" : "paramètre ignoré")
        .containsExactlyElementsOf(kept ? List.of() : ALL);
    assertThat(listBody.get("total").asInt()).isEqualTo(kept ? 0 : ALL.size());

    Response grouped =
        get(owner(), Paths.boardCards(T2Fixture.BOARD) + "?lists=" + LIST + "&" + raw);
    assertThat(grouped.statusCode())
        .as("statut, route groupée : %s", abbreviated(grouped))
        .isEqualTo(200);
    JsonNode page = json(grouped).get(String.valueOf(LIST));
    assertThat(LotCReads.itemIds(page))
        .as("cartes de la route groupée")
        .containsExactlyElementsOf(kept ? List.of() : ALL);
    assertThat(page.get("total").asInt()).isEqualTo(kept ? 0 : ALL.size());
  }

  @ParameterizedTest(name = "[{index}] {0} paires []")
  @ValueSource(ints = {64, 1100})
  @DisplayName(
      "SC-CARD-040 (B9) — au-delà de 64 niveaux, seul cf est ignoré : les autres filtres de la même requête s'appliquent encore")
  void otherFiltersStillApplyWhenCfIsDropped(int pairs) {
    Response list = get(owner(), Paths.listCards(LIST) + "?q=paiement&" + deepQuery(pairs));
    assertThat(list.statusCode()).as("statut : %s", abbreviated(list)).isEqualTo(200);
    assertThat(LotCReads.itemIds(json(list))).containsExactly(3010, 3011, 3014, 3027);
  }

  private static String abbreviated(Response r) {
    String body = r.asString();
    return body.length() > 200 ? body.substring(0, 200) + "…" : body;
  }
}
