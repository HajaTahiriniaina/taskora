package com.taskora.notification.domain.model;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PhpOracle;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-015 — règles d'entrée de {@code PushController::subscribe} identiques à l'oracle O2,
 * sauf les divergences décidées (notification-migration.md §5). Le corps mal formé est refusé par
 * l'adaptateur web (T2) avant les règles.
 */
class SubscriptionRulesOracleTest {
  private static final String SERVICE = "Service de notification du navigateur non reconnu.";
  private static final String KEYS = "Clés de notification invalides.";
  private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/abc";
  private static final String P = "B".repeat(87);
  private static final String A = "A".repeat(22);

  /** Cas du jeu K où Java répond autrement que PHP, avec la référence de la décision. */
  private record Divergence(String ref, SubscriptionRules.Outcome java) {}

  private static Divergence keys(String ref) {
    return new Divergence(ref, new SubscriptionRules.Rejected(KEYS));
  }

  private static Divergence noDevice() {
    // N-DV-6 : hypothèse retenue par Paul, à confirmer par l'utilisateur.
    return new Divergence("N-DV-6", new SubscriptionRules.Accepted(ENDPOINT, P, A, null));
  }

  private static final Map<String, Divergence> INTENTIONAL_DIVERGENCES =
      Map.ofEntries(
          entry("p256dh-number", keys("EN5")),
          entry("auth-number", keys("EN5")),
          entry("p256dh-lf", keys("EN6")),
          entry("p256dh-lf-200", keys("EN6")),
          entry("auth-lf", keys("EN6")),
          entry(
              "endpoint-lf-path",
              new Divergence("EN6 / N-DV-2", new SubscriptionRules.Rejected(SERVICE))),
          entry("device-number", noDevice()),
          entry("device-true", noDevice()),
          entry("device-array", noDevice()),
          entry("device-array-full", noDevice()),
          entry("device-object", noDevice()));

  /** Corps du jeu K qui sont des objets JSON (corps vide = {}) : seuls à atteindre le domaine. */
  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-subscription.json").stream()
        .filter(r -> object(r) != null)
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  /** Null si le corps n'est pas un objet JSON : l'adaptateur web le refuse (U13, T2). */
  private static JsonNode object(JsonNode result) {
    String raw = raw(result);
    try {
      JsonNode tree = PhpOracle.JSON.readTree(raw.isEmpty() ? "{}" : raw);
      return tree.isObject() ? tree : null;
    } catch (JacksonException e) {
      return null;
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> body(JsonNode result) {
    return (Map<String, Object>) PhpOracle.java(object(result));
  }

  private static SubscriptionRules.Outcome php(JsonNode result) {
    if (PhpOracle.threw(result)) {
      return new SubscriptionRules.Rejected(result.get("message").asString());
    }
    JsonNode v = result.get("value");
    return new SubscriptionRules.Accepted(
        PhpOracle.str(v.get("endpoint")),
        PhpOracle.str(v.get("p256dh")),
        PhpOracle.str(v.get("auth")),
        PhpOracle.text(v.get("device")));
  }

  private static String raw(JsonNode result) {
    return new String(PhpOracle.bytes(result.get("body")), StandardCharsets.UTF_8);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("SC-NOTIF-015 mêmes valeurs retenues et mêmes messages que subscribe")
  void sameAsPhp(String id, JsonNode result) {
    Divergence divergence = INTENTIONAL_DIVERGENCES.get(id);
    SubscriptionRules.Outcome expected = divergence == null ? php(result) : divergence.java();
    if (divergence != null) {
      assertThat(expected).as("divergence %s réelle", divergence.ref()).isNotEqualTo(php(result));
    }
    assertThat(SubscriptionRules.subscribe(body(result))).isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName(
      "SC-NOTIF-015 endpoint d'un désabonnement ou d'un test : celui de PHP ; non chaîne → vide"
          + " (EN5)")
  void endpointOf(String id, JsonNode result) {
    JsonNode endpoint = object(result).get("endpoint");
    boolean text = endpoint != null && endpoint.isString();
    String expected = text ? endpoint.asString() : "";
    if (text || endpoint == null || endpoint.isNull()) {
      assertThat(result.get("unsubscribe").get("value").asString()).isEqualTo(expected);
      assertThat(result.get("test").get("value").asString()).isEqualTo(expected);
    }
    assertThat(SubscriptionRules.endpointOf(body(result))).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-NOTIF-015 le jeu K couvre au moins 60 corps et toutes les divergences listées")
  void corpus() {
    assertThat(PhpOracle.results("t0-subscription.json")).hasSizeGreaterThanOrEqualTo(60);
    assertThat(PhpOracle.results("t0-subscription.json"))
        .extracting(r -> r.get("id").asString())
        .containsAll(INTENTIONAL_DIVERGENCES.keySet());
  }
}
