package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.taskora.identity.support.ApiTestBase;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * TK-1 — enveloppe du 401 : comme Lexik ({@code JsonResponse}), {@code Content-Type:
 * application/json} sans charset et {@code Cache-Control: no-cache, private}. Symfony de référence
 * : voir ErrorEnvelopeMirrorCompatibilityTest.
 */
class UnauthorizedEnvelopeIT extends ApiTestBase {
  private static final String U = "camille@exemple.fr";

  static Stream<Arguments> unauthorized() {
    return Stream.of(
        Arguments.of("sans jeton", (Function<String, String>) t -> null),
        Arguments.of("jeton invalide", (Function<String, String>) t -> TOKENS.badSignature(U)),
        Arguments.of("jeton expiré", (Function<String, String>) t -> TOKENS.expired(U)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unauthorized")
  @DisplayName("TK-1 — 401 : Content-Type sans charset, Cache-Control « no-cache, private »")
  void envelope(String name, Function<String, String> token) throws Exception {
    String jwt = token.apply(U);
    MvcResult r =
        mvc.perform(
                jwt == null
                    ? get("/api/me")
                    : get("/api/me").header("Authorization", "Bearer " + jwt))
            .andReturn();
    assertThat(r.getResponse().getStatus()).isEqualTo(401);
    assertThat(r.getResponse().getHeaders("Content-Type")).isEqualTo(List.of("application/json"));
    assertThat(r.getResponse().getHeaders("Cache-Control")).isEqualTo(List.of("no-cache, private"));
    assertThat(r.getResponse().getHeader("WWW-Authenticate")).isEqualTo("Bearer");
  }
}
