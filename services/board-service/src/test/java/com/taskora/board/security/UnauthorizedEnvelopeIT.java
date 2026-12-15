package com.taskora.board.security;

import static com.taskora.board.support.Fixture.ALICE_EMAIL;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ApiTestBase;
import io.restassured.response.Response;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * TK-1 — enveloppe du 401 : comme Lexik ({@code JsonResponse}), {@code Content-Type:
 * application/json} sans charset et {@code Cache-Control: no-cache, private}, sur un vrai Tomcat.
 * Symfony de référence : voir ErrorEnvelopeMirrorCompatibilityTest.
 */
class UnauthorizedEnvelopeIT extends ApiTestBase {
  static Stream<Arguments> unauthorized() {
    return Stream.of(
        Arguments.of("sans jeton", (Supplier<String>) () -> null),
        Arguments.of("jeton invalide", (Supplier<String>) () -> TOKENS.badSignature(ALICE_EMAIL)),
        Arguments.of("jeton expiré", (Supplier<String>) () -> TOKENS.expired(ALICE_EMAIL)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unauthorized")
  @DisplayName("TK-1 — 401 : Content-Type sans charset, Cache-Control « no-cache, private »")
  void envelope(String name, Supplier<String> token) {
    Response r = get(token.get(), "/api/boards");
    assertThat(r.statusCode()).isEqualTo(401);
    assertThat(r.getHeaders().getValues("Content-Type")).isEqualTo(List.of("application/json"));
    assertThat(r.getHeaders().getValues("Cache-Control")).isEqualTo(List.of("no-cache, private"));
    assertThat(r.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
  }
}
