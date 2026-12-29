package com.taskora.identity.contract;

import org.assertj.core.api.SoftAssertions;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Comparaison d'une réponse d'identity-service à la réponse enregistrée de Symfony. */
final class ContractReply {
  /** Valeur enregistrée de Symfony visée par la divergence D-RETRAIT-LOTS. */
  static final String SYMFONY_CACHE_CONTROL = "no-cache, private";

  /** Valeur des services, exigée à sa place : plus stricte, rien n'est gardé en cache. */
  static final String SERVICE_CACHE_CONTROL = "no-cache, no-store, max-age=0, must-revalidate";

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private ContractReply() {}

  /**
   * Divergence nommée D-RETRAIT-LOTS : là, et seulement là, où Symfony a enregistré {@code
   * no-cache, private}, la valeur attendue est exactement celle des services.
   */
  private static String dRetraitLots(String header, String recorded) {
    return "Cache-Control".equalsIgnoreCase(header) && SYMFONY_CACHE_CONTROL.equals(recorded)
        ? SERVICE_CACHE_CONTROL
        : recorded;
  }

  /** Toutes les différences sont signalées, pas seulement la première. */
  static void assertReply(String label, MockHttpServletResponse actual, JsonNode expected) {
    var all = new SoftAssertions();
    all.assertThat(actual.getStatus())
        .as("%s : statut", label)
        .isEqualTo(expected.get("status").asInt());
    expected
        .get("headers")
        .properties()
        .forEach(h ->
            all.assertThat(actual.getHeader(h.getKey()))
                .as("%s : %s", label, h.getKey())
                .isEqualTo(dRetraitLots(h.getKey(), h.getValue().asString())));
    all.assertThat(JSON.readTree(actual.getContentAsByteArray()))
        .as("%s : corps", label)
        .isEqualTo(expected.get("body"));
    all.assertAll();
  }
}
