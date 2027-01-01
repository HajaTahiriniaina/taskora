package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.TokenFactory;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * SC-MOB-020 : la connexion du web est figée, octet pour octet. Classe écrite et jouée avant le lot
 * 2 : elle ne cite rien de ce qu'il ajoute. L'horloge est fixe et RS256 est déterministe : deux
 * connexions identiques rendent le même jeton.
 */
class LoginWithoutRefreshUnchangedIT extends ApiTestBase {
  private static final String CREDENTIALS =
      "\"email\":\"camille@exemple.fr\",\"password\":\"motdepasse\"";
  private static final Map<String, List<String>> COMMON_HEADERS =
      Map.of(
          "Cache-Control", List.of("no-cache, no-store, max-age=0, must-revalidate"),
          "Content-Type", List.of("application/json"),
          "Expires", List.of("0"),
          "Pragma", List.of("no-cache"),
          "X-Content-Type-Options", List.of("nosniff"),
          "X-Frame-Options", List.of("DENY"),
          "X-XSS-Protection", List.of("0"));

  @BeforeEach
  void account() throws Exception {
    registeredToken("Camille", "camille@exemple.fr", "motdepasse");
  }

  private MvcResult post(String fields) throws Exception {
    return postJson("/api/auth/login", "{" + fields + "}");
  }

  /** Tous les en-têtes de la réponse. */
  private static Map<String, List<String>> headers(MvcResult r) {
    Map<String, List<String>> headers = new TreeMap<>();
    for (String name : r.getResponse().getHeaderNames()) {
      headers.put(name, r.getResponse().getHeaders(name));
    }
    return headers;
  }

  @Test
  @DisplayName("SC-MOB-020 réussite : corps, en-têtes et durée de 7 jours d'avant le lot 2")
  void success() throws Exception {
    MvcResult r = post(CREDENTIALS);

    assertThat(r.getResponse().getStatus()).isEqualTo(200);
    String token = json(r).get("token").asString();
    Object color =
        query("SELECT avatar_color FROM identity.user_account").getFirst().get("avatar_color");
    assertThat(body(r))
        .isEqualTo(
            "{\"token\":\""
                + token
                + "\",\"user\":{\"id\":1,\"name\":\"Camille\",\"email\":\"camille@exemple.fr\","
                + "\"avatarColor\":\""
                + color
                + "\"}}");
    assertThat(headers(r)).isEqualTo(COMMON_HEADERS);
    JsonNode claims = JSON.readTree(TokenFactory.decodePart(token, 1));
    assertThat(claims.propertyNames())
        .containsExactlyInAnyOrder("iat", "exp", "roles", "username", "uid");
    assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(604_800);
  }

  @Test
  @DisplayName("SC-MOB-020 refus : corps et en-têtes d'avant le lot 2")
  void failure() throws Exception {
    MvcResult r = post("\"email\":\"camille@exemple.fr\",\"password\":\"mauvais\"");

    assertThat(r.getResponse().getStatus()).isEqualTo(401);
    assertThat(body(r)).isEqualTo("{\"code\":401,\"message\":\"Invalid credentials.\"}");
    Map<String, List<String>> expected = new TreeMap<>(COMMON_HEADERS);
    expected.put("WWW-Authenticate", List.of("Bearer"));
    assertThat(headers(r)).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "false",
        "null",
        "\"true\"",
        "\"\"",
        "1",
        "0",
        "1.0",
        "[true]",
        "{\"refresh\":true}",
        "[]"
      })
  @DisplayName("SC-MOB-020 refresh autre que true : réponse identique à l'octet près")
  void anythingButTrue(String value) throws Exception {
    for (String password : List.of("motdepasse", "mauvais")) {
      String fields = "\"email\":\"camille@exemple.fr\",\"password\":\"" + password + "\"";
      MvcResult web = post(fields);

      for (String body :
          List.of(fields + ",\"refresh\":" + value, "\"refresh\":" + value + "," + fields)) {
        MvcResult r = post(body);
        assertThat(r.getResponse().getStatus()).isEqualTo(web.getResponse().getStatus());
        assertThat(r.getResponse().getContentAsByteArray())
            .isEqualTo(web.getResponse().getContentAsByteArray());
        assertThat(headers(r)).isEqualTo(headers(web));
      }
    }
  }

  @Test
  @DisplayName("SC-MOB-020 autre casse de la clé : ignorée")
  void otherKeyCase() throws Exception {
    assertThat(
            post(CREDENTIALS + ",\"Refresh\":true,\"REFRESH\":true")
                .getResponse()
                .getContentAsByteArray())
        .isEqualTo(post(CREDENTIALS).getResponse().getContentAsByteArray());
  }
}
