package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Oracle;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-041 — O20 : {@code (new JsonResponse(['error' => $s]))->getContent()} par le vrai code
 * de Symfony ({@code t1-json-response.json}, options 15 = {@code JSON_HEX_TAG | JSON_HEX_APOS |
 * JSON_HEX_AMP | JSON_HEX_QUOT}). Classe attendue : {@code adapter.in.web.JsonResponseBody}, {@code
 * public static byte[] encode(Map<String, ?> body)} (octets UTF-8, ordre d'insertion conservé,
 * valeurs chaîne ou entier). Appel par réflexion : les autres tests compilent sans elle. {@code
 * PhpJsonEncoder} (encodage de Doctrine) n'est pas modifié.
 */
class JsonResponseBodyTest {
  private static String encode(Map<String, ?> body) throws ReflectiveOperationException {
    Object out =
        Class.forName("com.taskora.attachment.adapter.in.web.JsonResponseBody")
            .getMethod("encode", Map.class)
            .invoke(null, body);
    assertThat(out).isInstanceOf(byte[].class);
    return new String((byte[]) out, StandardCharsets.UTF_8);
  }

  static Stream<Arguments> messages() {
    return T1Oracle.results("t1-json-response.json").stream()
        .map(r -> Arguments.of(PhpOracle.str(r.get("value")), r));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("messages")
  @DisplayName("SC-ATTACH-041 — O20 : corps d'erreur identique, octet pour octet, à JsonResponse")
  void sameAsSymfony(String expected, JsonNode oracle) throws ReflectiveOperationException {
    String message = PhpOracle.str(oracle.get("input"));
    assertThat(encode(Map.of("error", message))).isEqualTo(expected);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — O20 : le jeu J couvre guillemet, esperluette, apostrophe, chevrons, barres,"
          + " accent, émoji, U+0001 et U+2028")
  void charactersAreCovered() {
    String all =
        T1Oracle.results("t1-json-response.json").stream()
            .map(r -> PhpOracle.str(r.get("input")))
            .reduce("", String::concat);
    for (String c :
        new String[] {
          "\"",
          "&",
          "'",
          "<",
          ">",
          "/",
          "\\",
          "é",
          "😀",
          Character.toString(0x0001),
          Character.toString(0x2028)
        }) {
      assertThat(all).contains(c);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — corps Lexik : entier non cité et ordre des clés conservé (code puis message)")
  void lexikBody() throws ReflectiveOperationException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("code", 401);
    body.put("message", "JWT Token not found");
    assertThat(encode(body)).isEqualTo("{\"code\":401,\"message\":\"JWT Token not found\"}");
  }
}
