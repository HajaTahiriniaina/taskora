package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Oracle;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T1WebTestBase;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-009 — O19 : le convertisseur d'identifiant de Symfony (vrai code, {@code
 * t1-content-id.json}) documente la divergence DV-12. Pour chaque segment du jeu : s'il respecte
 * E12 ({@code [1-9][0-9]{0,9}} et ≤ 2147483647), la requête d'accès est faite ; sinon (dont « 01 »,
 * « 1.5 », « %201 », « +1 », « 1e3 » que Symfony prenait pour un entier) : 404 « Ressource
 * introuvable. », aucune requête d'accès, aucune lecture du stockage.
 */
class ContentIdOracleIT extends T1WebTestBase {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
  }

  private static boolean e12(String raw) {
    if (!raw.matches("[1-9][0-9]{0,9}")) {
      return false;
    }
    return Long.parseLong(raw) <= Integer.MAX_VALUE;
  }

  static Stream<Arguments> inputs() {
    return T1Oracle.results("t1-content-id.json").stream()
        .map(r -> Arguments.of(PhpOracle.str(r.get("input"))));
  }

  @ParameterizedTest(name = "[{0}]")
  @MethodSource("inputs")
  @DisplayName("SC-ATTACH-009 — O19 : segment du jeu d'identifiants, comportement de DV-12")
  void segment(String input) {
    String segment = input.replace(" ", "%20");
    T1Instrumentation.reset();
    Response r = getAs(T1Data.ALICE, "/api/attachments/" + segment + "/content");
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.text()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
    if (e12(input)) {
      assertThat(T1Instrumentation.attachmentStatements())
          .as("accès consulté pour %s", input)
          .isNotEmpty();
    } else {
      assertThat(T1Instrumentation.attachmentStatements()).as(input).isEmpty();
    }
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
  }

  @Test
  @DisplayName("SC-ATTACH-009 — O19 : le jeu contient les cas documentés de DV-12")
  void oracleCoversDocumentedCases() {
    List<String> inputs =
        T1Oracle.results("t1-content-id.json").stream()
            .map(r -> PhpOracle.str(r.get("input")))
            .toList();
    assertThat(inputs).contains("01", "1.5", "%201", "abc", "1abc", "0", "-1", "2147483648");
    JsonNode any = T1Oracle.results("t1-content-id.json").getFirst();
    assertThat(any.has("input")).isTrue();
  }
}
