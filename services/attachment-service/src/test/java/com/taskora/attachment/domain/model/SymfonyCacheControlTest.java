package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-006, 034, 009 — {@link SymfonyCacheControl} : directives triées par ordre alphabétique
 * et séparées par {@code ", "}, comme {@code ResponseHeaderBag} (contrat : {@code max-age=600,
 * private}, {@code max-age=86400, public}, {@code max-age=2592000, private}, {@code max-age=3600,
 * private}). Les valeurs du port ({@code Delivery.cacheControl}) ne changent pas : le tri est fait
 * par la couche web.
 */
class SymfonyCacheControlTest {

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "private, max-age=600|max-age=600, private",
        "public, max-age=86400|max-age=86400, public",
        "private, max-age=2592000|max-age=2592000, private",
        "private, max-age=3600|max-age=3600, private",
        "max-age=600, private|max-age=600, private",
        "no-cache, private|no-cache, private",
        "private, no-cache|no-cache, private",
        "public, max-age=31536000, immutable|immutable, max-age=31536000, public",
        "private|private",
        "private,max-age=600|max-age=600, private",
        "private ,  max-age=600|max-age=600, private"
      })
  @DisplayName("SC-ATTACH-006 — Cache-Control : directives triées, séparées par « , »")
  void sorted(String in, String out) {
    assertThat(SymfonyCacheControl.render(in)).isEqualTo(out);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"max-age=600, private", "max-age=86400, public", "no-cache, private"})
  @DisplayName("SC-ATTACH-034 — Cache-Control : le rendu est idempotent")
  void idempotent(String value) {
    assertThat(SymfonyCacheControl.render(SymfonyCacheControl.render(value))).isEqualTo(value);
  }
}
