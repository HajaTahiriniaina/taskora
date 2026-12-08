package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-022 (critique) — {@code Uploads::delivery} : affichage en ligne seulement pour les
 * images, le PDF et les médias de la liste blanche, type imposé ; tout le reste en pièce jointe au
 * type {@code application/octet-stream} (svg, html, js compris). Oracle O5.
 */
class DeliveryRulesOracleTest {

  static Stream<Arguments> delivery() {
    return PhpOracle.results("t0-delivery.json").stream()
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")), r.get("value")));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @MethodSource("delivery")
  @DisplayName("SC-ATTACH-022 — O5 : (inline, type) identiques à Uploads::delivery")
  void likeDelivery(String key, JsonNode expected) {
    DeliveryRule rule = DeliveryRules.of(key);
    assertThat(rule.inline()).as("inline").isEqualTo(expected.get("inline").asBoolean());
    assertThat(rule.type()).as("type").isEqualTo(expected.get("type").asString());
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"x.svg", "x.html", "x.htm", "x.js", "x.xhtml", "x.SVG", "x.mjs", "x.xml"})
  @DisplayName(
      "SC-ATTACH-022 — contenu actif (svg, html, js…) jamais en ligne : attachment et"
          + " application/octet-stream")
  void activeContentNeverInline(String name) {
    DeliveryRule rule = DeliveryRules.of("2026/11/" + PhpOracle.HEX + "/" + name);
    assertThat(rule.inline()).isFalse();
    assertThat(rule.type()).isEqualTo("application/octet-stream");
  }

  @Test
  @DisplayName("SC-ATTACH-022 — l'oracle O5 couvre svg, html, js et une clé sans extension")
  void oracleCoversActiveContent() {
    assertThat(PhpOracle.results("t0-delivery.json").stream().map(r -> r.get("input").asString()))
        .anyMatch(k -> k.endsWith(".svg"))
        .anyMatch(k -> k.endsWith(".html"))
        .anyMatch(k -> k.endsWith(".js"))
        .anyMatch(k -> k.endsWith("/sans-extension"));
  }
}
