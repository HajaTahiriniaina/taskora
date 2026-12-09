package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Oracle;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-006, 037 — O17 : {@code (new RedirectResponse($url, 302))->getContent()} par le vrai
 * code de Symfony ({@code t1-redirect-body.json}) : {@link RedirectBody#render(String)} rend les
 * mêmes octets (URL passée par {@code htmlspecialchars(…, ENT_QUOTES, 'UTF-8')} : {@code &} →
 * {@code &amp;}, {@code '} → {@code &#039;}, {@code "} → {@code &quot;}, {@code <} → {@code &lt;},
 * {@code >} → {@code &gt;}). Le gabarit de {@code src/main} est identique à la référence.
 */
class RedirectBodyOracleTest {
  static Stream<Arguments> urls() {
    return T1Oracle.results("t1-redirect-body.json").stream()
        .map(r -> Arguments.of(abbreviate(r.get("input").asString()), r));
  }

  private static String abbreviate(String s) {
    return s.length() > 80 ? s.substring(0, 80) + "…(" + s.length() + ")" : s;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("urls")
  @DisplayName("SC-ATTACH-006 — O17 : corps de redirection identique à RedirectResponse de Symfony")
  void sameAsSymfony(String label, JsonNode oracle) {
    String url = oracle.get("input").asString();
    assertThat(RedirectBody.render(url)).isEqualTo(PhpOracle.str(PhpOracle.value(oracle)));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-037 — O17 : le jeu L contient une URL de plus de 1 500 caractères (présignée réelle : 275)")
  void longUrlIsCovered() {
    assertThat(T1Oracle.results("t1-redirect-body.json"))
        .anyMatch(r -> r.get("input").asString().length() > 1500);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — gabarit : redirect.html.tmpl de src/main identique, octet pour octet, à la"
          + " référence du contrat (src/test/resources/t1)")
  void templateIsTheReference() throws IOException {
    byte[] reference;
    try (InputStream in = getClass().getResourceAsStream("/t1/redirect.html.tmpl")) {
      assertThat(in).isNotNull();
      reference = in.readAllBytes();
    }
    byte[] shipped;
    try (InputStream in = RedirectBody.class.getResourceAsStream("/web/redirect.html.tmpl")) {
      assertThat(in).as("gabarit src/main/resources/web/redirect.html.tmpl").isNotNull();
      shipped = in.readAllBytes();
    }
    assertThat(shipped).isEqualTo(reference);
    assertThat(new String(reference, StandardCharsets.UTF_8)).contains("{url}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — gabarit d'erreur : error.html.tmpl de src/main existe (statut et libellé"
          + " insérés, octets des pages de référence 400, 404 et 500)")
  void errorTemplateExists() throws IOException {
    try (InputStream in = RedirectBody.class.getResourceAsStream("/web/error.html.tmpl")) {
      assertThat(in).as("gabarit src/main/resources/web/error.html.tmpl").isNotNull();
      assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isNotBlank();
    }
  }
}
