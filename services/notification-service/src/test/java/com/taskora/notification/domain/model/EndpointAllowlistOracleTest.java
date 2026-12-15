package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PhpOracle;
import java.nio.charset.StandardCharsets;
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
 * SC-NOTIF-012 (critique) — liste blanche identique à {@code isAllowedEndpoint} (oracle O1), bornée
 * à 2 000 octets comme {@code subscribe} (O2), sauf les divergences décidées, toutes plus strictes
 * (notification-migration.md §5). <b>Aucun endpoint refusé par Symfony n'est accepté.</b>
 */
class EndpointAllowlistOracleTest {
  /** Entrées que PHP accepte et que Java refuse, avec la référence de la décision. */
  private static final Map<String, String> INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          Map.entry("port-zero", "N-DV-1"),
          Map.entry("port-zerozero", "N-DV-1"),
          Map.entry("port-empty", "N-DV-1"),
          Map.entry("user-empty", "N-DV-1"),
          Map.entry("user-colon-empty", "N-DV-1"),
          Map.entry("user-zero", "N-DV-1"),
          Map.entry("user-pass-only", "N-DV-1"),
          Map.entry("user-zero-pass", "N-DV-1"),
          Map.entry("apple-bare-dot", "N-DV-3"),
          Map.entry("apple-double-dot", "N-DV-3"),
          Map.entry("apple-hyphen", "N-DV-3"),
          Map.entry("windows-hyphen", "N-DV-3"),
          Map.entry("backslash-in-path", "N-DV-2"),
          Map.entry("ctl-path-lf", "N-DV-2"),
          Map.entry("ctl-end-lf", "N-DV-2"),
          Map.entry("ctl-path-crlf", "N-DV-2"),
          Map.entry("ctl-end-crlf", "N-DV-2"),
          Map.entry("ctl-path-tab", "N-DV-2"),
          Map.entry("ctl-end-tab", "N-DV-2"),
          Map.entry("ctl-path-space", "N-DV-2"),
          Map.entry("ctl-end-space", "N-DV-2"),
          Map.entry("ctl-path-nul", "N-DV-2"),
          Map.entry("ctl-end-nul", "N-DV-2"),
          Map.entry("ctl-path-del", "N-DV-2"),
          Map.entry("ctl-end-del", "N-DV-2"),
          Map.entry("ctl-path-vt", "N-DV-2"),
          Map.entry("ctl-end-vt", "N-DV-2"),
          Map.entry("path-unicode", "N-DV-2"),
          Map.entry("path-emoji", "N-DV-2"),
          Map.entry("path-quote", "N-DV-2"),
          Map.entry("path-brackets", "N-DV-2"),
          Map.entry("path-pipe", "N-DV-2"),
          Map.entry("path-brace", "N-DV-2"),
          Map.entry("path-bad-percent", "N-DV-2"),
          Map.entry("path-caret", "N-DV-2"),
          Map.entry("binary-path", "N-DV-2"),
          Map.entry("len-2b-1999", "N-DV-2"),
          Map.entry("len-2b-2000", "N-DV-2"),
          Map.entry("len-3b-1999", "N-DV-2"),
          Map.entry("len-3b-2000", "N-DV-2"));

  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-endpoint.json").stream()
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  /** Règle de Symfony à l'abonnement : {@code isAllowedEndpoint} et {@code strlen <= 2000}. */
  private static boolean symfony(JsonNode result) {
    return result.get("value").asBoolean() && PhpOracle.bytes(result.get("in")).length <= 2000;
  }

  /** Entrée non UTF-8 : lue octet pour octet (elle ne peut pas arriver autrement en Java). */
  private static boolean java(JsonNode result) {
    JsonNode in = result.get("in");
    return EndpointAllowlist.isAllowed(
        PhpOracle.isBinary(in)
            ? new String(PhpOracle.bytes(in), StandardCharsets.ISO_8859_1)
            : in.asString());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("SC-NOTIF-012 même décision que Symfony, ou divergence listée plus stricte")
  void sameAsSymfony(String id, JsonNode result) {
    boolean divergent = INTENTIONAL_DIVERGENCES.containsKey(id);
    if (divergent) {
      assertThat(symfony(result)).as("divergence %s réelle", id).isTrue();
    }
    assertThat(java(result)).isEqualTo(symfony(result) && !divergent);
  }

  @Test
  @DisplayName("SC-NOTIF-012 0 entrée acceptée par Java et refusée par Symfony")
  void neverMorePermissive() {
    List<String> morePermissive =
        PhpOracle.results("t0-endpoint.json").stream()
            .filter(r -> !symfony(r) && java(r))
            .map(r -> r.get("id").asString())
            .toList();
    assertThat(morePermissive).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-012 le jeu E couvre au moins 100 entrées et les divergences listées")
  void corpus() {
    assertThat(PhpOracle.results("t0-endpoint.json")).hasSizeGreaterThanOrEqualTo(100);
    assertThat(PhpOracle.results("t0-endpoint.json"))
        .extracting(r -> r.get("id").asString())
        .containsAll(INTENTIONAL_DIVERGENCES.keySet());
  }
}
