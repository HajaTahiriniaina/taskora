package com.taskora.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-GW-003 : mêmes octets et mêmes en-têtes que {@code LexikAuthenticationEntryPoint} d'identity
 * (JsonMapper compact ; Content-Type sans charset ; Cache-Control « no-cache, private » ;
 * WWW-Authenticate Bearer, TK-1 / D-TK1-1).
 */
class LexikErrorResponseTest {
  static Stream<Arguments> errors() {
    return Stream.of(
        Arguments.of(LexikError.NOT_FOUND, "{\"code\":401,\"message\":\"JWT Token not found\"}"),
        Arguments.of(LexikError.INVALID, "{\"code\":401,\"message\":\"Invalid JWT Token\"}"),
        Arguments.of(LexikError.EXPIRED, "{\"code\":401,\"message\":\"Expired JWT Token\"}"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("errors")
  @DisplayName("SC-GW-003 — 401 : corps en octets et en-têtes identiques à identity-service")
  void bytesAndHeadersMatchIdentity(LexikError error, String expectedBody) {
    LexikErrorResponse response = LexikErrorResponse.of(error);

    assertThat(response.status()).isEqualTo(401);
    assertThat(response.body()).isEqualTo(expectedBody.getBytes(StandardCharsets.UTF_8));
    assertThat(response.headers())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "Content-Type", "application/json",
                "Cache-Control", "no-cache, private",
                "WWW-Authenticate", "Bearer"));
  }

  @org.junit.jupiter.api.Test
  @DisplayName("SC-GW-003 — le corps est reconstruit à chaque appel (tableau d'octets non partagé)")
  void bodyIsNotSharedBetweenCalls() {
    byte[] first = LexikErrorResponse.of(LexikError.INVALID).body();
    first[0] = 'X';

    assertThat(LexikErrorResponse.of(LexikError.INVALID).body()[0]).isEqualTo((byte) '{');
  }
}
