package com.taskora.gateway.routing;

import static com.taskora.gateway.support.GatewayAnswers.assertNoBodyAfterHead;
import static com.taskora.gateway.support.GatewayAnswers.assertNotFound;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.TargetRecorder;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-RETRAIT-007 — préfixes publics sans service : même 404, sans jeton ou avec un jeton invalide.
 * {@code /api/auth/**} reste relayé à identity.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TargetRecorder.class)
class PublicPrefixWithoutServiceTest {
  private static final GatewayFixture FIX = GatewayFixture.create(java.util.Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired TargetRecorder recorder;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    recorder.clear();
  }

  static Stream<String> publicTargetsWithoutService() {
    return Stream.of(
        "/api/auth",
        "/api/auth?x=1",
        "/api/authX",
        "/api/authorize/me",
        "/api/health/",
        "/api/health/ready",
        "/api/healthX",
        "/api/health-check");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("publicTargetsWithoutService")
  @DisplayName("SC-RETRAIT-007 — préfixe public sans service : 404 exact, quel que soit le jeton")
  void publicPrefixWithoutServiceIsNotFound(String target) {
    String[] authorizations = {
      null,
      "Authorization: Bearer a.b.c",
      "Authorization: Basic YWxhZGRpbg==",
      "Authorization: Bearer " + FIX.tokens.expired("a@exemple.fr"),
      FIX.bearer("camille@exemple.fr")
    };
    for (String authorization : authorizations) {
      String[] lines = authorization == null ? new String[0] : new String[] {authorization};
      for (String method : new String[] {"GET", "HEAD", "POST", "DELETE", "OPTIONS"}) {
        assertNotFound(
            RawHttp.send(port, method, target, lines), method, method + " " + authorization);
      }
    }
    assertNoBodyAfterHead(port, target);
    assertThat(recorder.targets()).isEmpty();
    assertThat(FIX.totalHits()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {"/api/auth/", "/api/auth/login", "/api/auth/register", "/api/auth/inconnu/x"})
  @DisplayName("SC-RETRAIT-007 — /api/auth/** reste relayé à identity sans jeton")
  void authSubPathsStayWithIdentity(String target) {
    RawHttp.Response r = RawHttp.send(port, "POST", target, "{}".getBytes());

    assertThat(r.status()).isEqualTo(200);
    assertThat(r.bodyText()).isEqualTo("IDENTITY_UPSTREAM");
    assertThat(FIX.totalHits()).isEqualTo(1);
  }
}
