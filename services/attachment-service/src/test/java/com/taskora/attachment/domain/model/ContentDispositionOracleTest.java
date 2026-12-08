package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.support.PhpOracle;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-022 (critique) — nom de repli ASCII ({@code Uploads::asciiFallback}, O6) et en-tête
 * {@code Content-Disposition} ({@code HeaderUtils::makeDisposition} de Symfony 8.1, O7), refus
 * compris. Les noms non UTF-8 (refusés par Symfony String) ne sont pas représentables en Java.
 */
class ContentDispositionOracleTest {
  private static final Slugger SLUGGER = new IcuAsciiSlugger();

  static Stream<Arguments> fallbacks() {
    return PhpOracle.results("t0-ascii-fallback.json").stream()
        .filter(r -> !PhpOracle.isBinary(r.get("input")))
        .filter(r -> !StorageKeyFactoryOracleTest.slugTolerated(r.get("input").asString()))
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")), r));
  }

  static Stream<Arguments> dispositions() {
    return PhpOracle.results("t0-disposition.json").stream()
        .filter(r -> !PhpOracle.isBinary(r.get("input")))
        .filter(r -> !StorageKeyFactoryOracleTest.slugTolerated(r.get("input").asString()))
        .map(r -> Arguments.of(r.get("disposition").asString(), PhpOracle.str(r.get("input")), r));
  }

  @ParameterizedTest(name = "[{index}] « {0} »")
  @MethodSource("fallbacks")
  @DisplayName("SC-ATTACH-022 — O6 : AsciiFallback identique à Uploads::asciiFallback")
  void fallbackLikePhp(String name, JsonNode oracle) {
    assertThat(PhpOracle.threw(oracle)).isFalse();
    assertThat(AsciiFallback.of(name, SLUGGER)).isEqualTo(PhpOracle.str(PhpOracle.value(oracle)));
  }

  @ParameterizedTest(name = "[{index}] {0} « {1} »")
  @MethodSource("dispositions")
  @DisplayName(
      "SC-ATTACH-022 — O7 : Content-Disposition identique à HeaderUtils::makeDisposition, même"
          + " refus et même message pour « / » et « \\ »")
  void dispositionLikeSymfony(String disposition, String name, JsonNode oracle) {
    if (PhpOracle.threw(oracle)) {
      assertThatThrownBy(
              () -> ContentDisposition.make(disposition, name, AsciiFallback.of(name, SLUGGER)))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage(PhpOracle.exceptionMessage(oracle));
      return;
    }
    assertThat(ContentDisposition.make(disposition, name, AsciiFallback.of(name, SLUGGER)))
        .isEqualTo(PhpOracle.str(PhpOracle.value(oracle)));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-022 — repli non ASCII, « % » dans le repli et disposition inconnue refusés comme"
          + " Symfony")
  void symfonyRefusals() {
    assertThatThrownBy(() -> ContentDisposition.make("inline", "a.pdf", "é.pdf"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The filename fallback must only contain ASCII characters.");
    assertThatThrownBy(() -> ContentDisposition.make("inline", "a.pdf", "a%b.pdf"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The filename fallback cannot contain the \"%\" character.");
    assertThatThrownBy(() -> ContentDisposition.make("download", "a.pdf", "a.pdf"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("The disposition must be either \"attachment\" or \"inline\".");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-022 — repli identique au nom : un seul paramètre filename, entre guillemets si besoin")
  void sameFallback() {
    assertThat(ContentDisposition.make("attachment", "a.pdf", "a.pdf"))
        .isEqualTo("attachment; filename=a.pdf");
    assertThat(ContentDisposition.make("inline", "a b.pdf", "a b.pdf"))
        .isEqualTo("inline; filename=\"a b.pdf\"");
  }
}
