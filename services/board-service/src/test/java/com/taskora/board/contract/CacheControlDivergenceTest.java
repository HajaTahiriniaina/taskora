package com.taskora.board.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-RETRAIT-015 — mutations de la divergence D-RETRAIT-LOTS : sur chaque réponse enregistrée,
 * seule la valeur exacte attendue passe.
 */
class CacheControlDivergenceTest {
  private static JsonNode recorded() {
    return Golden.read("symfony-board.json").get("observations");
  }

  private static ObjectNode headers(JsonNode observations, String label) {
    return (ObjectNode) observations.get(label).get("headers");
  }

  /** Valeur de board-service : celle de Symfony sans jeton, la sienne ailleurs. */
  private static String conforming(String label) {
    return label.contains(Golden.ANONYMOUS)
        ? Golden.SYMFONY_CACHE_CONTROL
        : Golden.SERVICE_CACHE_CONTROL;
  }

  /** Ce que rend un service conforme : l'enregistrement, avec sa propre politique de cache. */
  private static JsonNode service() {
    JsonNode actual = recorded();
    for (String label : actual.propertyNames()) {
      headers(actual, label).put("cache-control", conforming(label));
    }
    return actual;
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-015 — D-RETRAIT-LOTS : seule la valeur attendue passe, réponse par réponse (sans"
          + " jeton : celle de Symfony) ; absente, private ou avec cache restent rouges")
  void onlyTheExactServiceValuePasses() {
    JsonNode expected = Golden.dRetraitLots(recorded());
    assertThat(recorded().size()).isEqualTo(51);
    assertThat(recorded().propertyNames())
        .filteredOn(label -> label.contains(Golden.ANONYMOUS))
        .hasSize(2);
    assertThatCode(() -> Golden.assertSame(expected, service())).doesNotThrowAnyException();
    for (String label : recorded().propertyNames()) {
      assertThat(headers(recorded(), label).get("cache-control").asString())
          .as(label)
          .isEqualTo(Golden.SYMFONY_CACHE_CONTROL);
      for (String mutation :
          new String[] {
            null,
            "private",
            "max-age=3600, private",
            "public, max-age=600",
            "no-cache, no-store, max-age=60, must-revalidate",
            Golden.SYMFONY_CACHE_CONTROL,
            Golden.SERVICE_CACHE_CONTROL
          }) {
        if (conforming(label).equals(mutation)) {
          continue;
        }
        JsonNode actual = service();
        if (mutation == null) {
          headers(actual, label).remove("cache-control");
        } else {
          headers(actual, label).put("cache-control", mutation);
        }
        assertThatThrownBy(() -> Golden.assertSame(expected, actual))
            .as("%s : %s", label, mutation)
            .isInstanceOf(AssertionError.class);
      }
    }
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-015 — D-RETRAIT-LOTS : une autre valeur enregistrée de Symfony reste exigée telle"
          + " quelle")
  void otherRecordedValuesAreNotRewritten() {
    JsonNode recorded = recorded();
    String label = recorded.propertyNames().iterator().next();
    headers(recorded, label).put("cache-control", "max-age=3600, private");
    assertThat(Golden.dRetraitLots(recorded).get(label)).isEqualTo(recorded.get(label));
  }
}
