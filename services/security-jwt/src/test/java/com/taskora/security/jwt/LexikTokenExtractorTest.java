package com.taskora.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-GW-003 : copie de {@code identity…LexikTokenExtractor} (AuthorizationHeaderTokenExtractor de
 * Lexik) : l'en-tête se découpe en exactement deux morceaux sur l'espace, le premier valant
 * « Bearer » (casse ignorée), le second non vide. Sinon : aucun jeton (→ « JWT Token not found »).
 */
class LexikTokenExtractorTest {
  private final LexikTokenExtractor extractor = new LexikTokenExtractor();

  static Stream<Arguments> accepted() {
    return Stream.of(
        Arguments.of("Bearer abc.def.ghi", "abc.def.ghi"),
        Arguments.of("bearer abc", "abc"),
        Arguments.of("BEARER abc", "abc"),
        Arguments.of("BeArEr abc", "abc"),
        Arguments.of("Bearer x", "x"));
  }

  static Stream<String> refused() {
    return Stream.of(
        "",
        "Bearer",
        "Bearer ",
        "Bearer  abc",
        "Bearer abc ",
        " Bearer abc",
        "Bearer abc def",
        "Basic abc",
        "Bearerabc",
        "Bearer\tabc",
        "Token abc",
        "abc");
  }

  @ParameterizedTest(name = "« {0} »")
  @MethodSource("accepted")
  @DisplayName("SC-GW-003 — en-tête bien formé : le jeton est extrait")
  void extractsToken(String header, String token) {
    assertThat(extractor.extract(header)).isEqualTo(Optional.of(token));
  }

  @ParameterizedTest(name = "« {0} »")
  @MethodSource("refused")
  @DisplayName("SC-GW-003 — en-tête mal formé : aucun jeton")
  void refusesMalformedHeader(String header) {
    assertThat(extractor.extract(header)).isEmpty();
  }

  @Test
  @DisplayName("SC-GW-003 — en-tête absent (null) : aucun jeton")
  void absentHeader() {
    assertThat(extractor.extract(null)).isEmpty();
  }
}
