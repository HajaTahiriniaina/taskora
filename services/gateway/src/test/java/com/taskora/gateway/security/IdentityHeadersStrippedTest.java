package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-005 — X-User-Id, X-Forwarded-User, X-Internal-Secret et tout X-Internal-* entrants sont
 * supprimés avant tout autre filtre, sur toutes les routes (G-ADR-6 point 4), insensible à la casse
 * ; la gateway n'injecte aucun en-tête d'identité (DP-GW-2).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdentityHeadersStrippedTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  private List<String> headerNamesSeenBy(String key) {
    List<LoggedRequest> seen =
        FIX.server(key)
            .findAll(
                com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor(
                    com.github.tomakehurst.wiremock.client.WireMock.anyUrl()));
    assertThat(seen).as("l'amont " + key + " a reçu la requête").hasSize(1);
    return seen.getFirst().getHeaders().all().stream()
        .map(HttpHeader::key)
        .map(k -> k.toLowerCase(Locale.ROOT))
        .toList();
  }

  static Stream<Arguments> casings() {
    return Stream.of(
        Arguments.of(
            (Object)
                new String[] {
                  "X-User-Id: 42", "X-Forwarded-User: admin", "X-Internal-Secret: s3cret-test"
                }),
        Arguments.of(
            (Object)
                new String[] {
                  "x-user-id: 42", "x-forwarded-user: admin", "x-internal-secret: s3cret-test"
                }),
        Arguments.of(
            (Object)
                new String[] {
                  "X-USER-ID: 42", "X-FORWARDED-USER: admin", "X-INTERNAL-SECRET: s3cret-test"
                }));
  }

  @ParameterizedTest
  @MethodSource("casings")
  @DisplayName(
      "SC-GW-005 — X-User-Id, X-Forwarded-User, X-Internal-Secret n'atteignent jamais l'amont (toutes casses)")
  void identityHeadersNeverReachUpstream(String[] forged) {
    String[] headers = new String[forged.length + 2];
    System.arraycopy(forged, 0, headers, 0, forged.length);
    headers[forged.length] = FIX.bearer("camille@exemple.fr");
    headers[forged.length + 1] = "X-Request-Id: keep-me";

    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", headers);

    assertThat(r.status()).isEqualTo(200);
    List<String> seen = headerNamesSeenBy("BOARD_T1_UPSTREAM");
    assertThat(seen).doesNotContain("x-user-id", "x-forwarded-user", "x-internal-secret");
    assertThat(seen).as("les autres en-têtes passent").contains("x-request-id", "authorization");
  }

  @Test
  @DisplayName("SC-GW-005 — tout en-tête préfixé X-Internal- est supprimé, doublons compris")
  void internalPrefixAndDuplicatesAreStripped() {
    RawHttp.Response r =
        RawHttp.send(
            port,
            "GET",
            "/api/boards",
            FIX.bearer("camille@exemple.fr"),
            "X-Internal-Foo: 1",
            "X-INTERNAL-BAR: 2",
            "x-internal-: 3",
            "X-User-Id: 1",
            "X-User-Id: 2",
            "X-Forwarded-User: a",
            "X-Forwarded-User: b");

    assertThat(r.status()).isEqualTo(200);
    assertThat(headerNamesSeenBy("BOARD_T1_UPSTREAM"))
        .noneMatch(n -> n.startsWith("x-internal-"))
        .doesNotContain("x-user-id", "x-forwarded-user");
  }

  @Test
  @DisplayName("SC-GW-005 — la suppression vaut aussi sur les routes publiques (/api/auth/login)")
  void strippedOnPublicRoutesToo() {
    RawHttp.Response r =
        RawHttp.send(
            port,
            "POST",
            "/api/auth/login",
            "{}".getBytes(),
            "X-User-Id: 1",
            "X-Forwarded-User: admin",
            "X-Internal-Secret: s3cret-test");

    assertThat(r.status()).isEqualTo(200);
    assertThat(headerNamesSeenBy("IDENTITY_UPSTREAM"))
        .doesNotContain("x-user-id", "x-forwarded-user", "x-internal-secret");
  }

  @Test
  @DisplayName(
      "SC-GW-005 — la suppression précède le contrôle du jeton : requête refusée, aucun appel amont")
  void forgedHeadersWithoutTokenGive401AndNoUpstreamCall() {
    RawHttp.Response r =
        RawHttp.send(port, "GET", "/api/boards", "X-User-Id: 1", "X-Internal-Secret: s3cret-test");

    assertThat(r.status()).isEqualTo(401);
    assertThat(FIX.totalHits()).isZero();
  }

  @Test
  @DisplayName("SC-GW-005 — aucun en-tête d'identité n'est injecté vers l'amont (DP-GW-2)")
  void noIdentityHeaderIsInjected() {
    RawHttp.send(port, "GET", "/api/boards", FIX.bearer("camille@exemple.fr"));

    assertThat(headerNamesSeenBy("BOARD_T1_UPSTREAM"))
        .noneMatch(n ->
            n.startsWith("x-user") || n.startsWith("x-internal") || "x-forwarded-user".equals(n));
  }
}
