package com.taskora.identity.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-RETRAIT-015 — mutations de la divergence D-RETRAIT-LOTS : sur chaque réponse enregistrée,
 * seule la valeur exacte des services passe.
 */
class CacheControlDivergenceTest {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static List<JsonNode> recordedReplies() throws IOException {
    try (InputStream in =
        CacheControlDivergenceTest.class.getResourceAsStream(
            "/contract-golden/symfony-identity.json")) {
      JsonNode golden = JSON.readTree(in);
      List<JsonNode> replies = new ArrayList<>();
      replies.add(golden.get("wrongPassword"));
      golden.get("users").forEach(u -> replies.add(u.get("me")));
      return replies;
    }
  }

  private static MockHttpServletResponse response(JsonNode recorded, String cacheControl) {
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.setStatus(recorded.get("status").asInt());
    recorded
        .get("headers")
        .properties()
        .forEach(h -> {
          if (!"Cache-Control".equals(h.getKey())) {
            response.addHeader(h.getKey(), h.getValue().asString());
          }
        });
    if (cacheControl != null) {
      response.addHeader("Cache-Control", cacheControl);
    }
    try {
      response.getOutputStream().write(JSON.writeValueAsBytes(recorded.get("body")));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
    return response;
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-015 — D-RETRAIT-LOTS : la valeur des services passe ; absente, private, avec cache"
          + " ou celle de Symfony restent rouges")
  void onlyTheExactServiceValuePasses() throws IOException {
    List<JsonNode> replies = recordedReplies();
    assertThat(replies).hasSize(4);
    for (JsonNode recorded : replies) {
      assertThat(recorded.get("headers").get("Cache-Control").asString())
          .isEqualTo(ContractReply.SYMFONY_CACHE_CONTROL);
      assertThatCode(() ->
              ContractReply.assertReply(
                  "service", response(recorded, ContractReply.SERVICE_CACHE_CONTROL), recorded))
          .doesNotThrowAnyException();
      for (String mutation :
          new String[] {
            null,
            "private",
            "max-age=3600, private",
            "public, max-age=600",
            "no-cache, no-store, max-age=60, must-revalidate",
            ContractReply.SYMFONY_CACHE_CONTROL
          }) {
        assertThatThrownBy(
                () -> ContractReply.assertReply("mutation", response(recorded, mutation), recorded))
            .as("Cache-Control %s", mutation)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("Cache-Control");
      }
    }
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-015 — D-RETRAIT-LOTS : une autre valeur enregistrée de Symfony reste exigée telle"
          + " quelle")
  void otherRecordedValuesAreNotRewritten() throws IOException {
    ObjectNode recorded = (ObjectNode) recordedReplies().getFirst().deepCopy();
    ((ObjectNode) recorded.get("headers")).put("Cache-Control", "max-age=3600, private");
    assertThatThrownBy(() ->
            ContractReply.assertReply(
                "autre", response(recorded, ContractReply.SERVICE_CACHE_CONTROL), recorded))
        .isInstanceOf(AssertionError.class);
  }
}
