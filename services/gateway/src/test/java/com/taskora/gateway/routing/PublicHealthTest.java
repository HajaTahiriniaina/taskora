package com.taskora.gateway.routing;

import static com.taskora.gateway.support.GatewayAnswers.assertHealthy;
import static com.taskora.gateway.support.GatewayAnswers.assertNoBodyAfterHead;
import static com.taskora.gateway.support.GatewayAnswers.assertNotFound;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.TargetRecorder;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-RETRAIT-009 — GET et HEAD /api/health rendus par la gateway, sans jeton et sans amont. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TargetRecorder.class)
class PublicHealthTest {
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
    FIX.writeUpstreams(java.util.Map.of());
    recorder.clear();
  }

  private void assertNoUpstreamCalled() {
    assertThat(recorder.targets()).isEmpty();
    assertThat(FIX.totalHits()).isZero();
  }

  static Stream<String> authorizations() {
    GatewayFixture fix = FIX;
    return Stream.of(
        "",
        "Authorization: Bearer",
        "Authorization: Bearer a.b.c",
        "Authorization: Basic YWxhZGRpbg==",
        "Authorization: Bearer " + fix.tokens.expired("a@exemple.fr"),
        "Authorization: Bearer " + fix.tokens.badSignature("a@exemple.fr"),
        fix.bearer("camille@exemple.fr"));
  }

  @ParameterizedTest(name = "[{0}]")
  @MethodSource("authorizations")
  @DisplayName(
      "SC-RETRAIT-009 — GET et HEAD /api/health : 200 exact quel que soit Authorization, requête ignorée")
  void healthIsAnsweredByTheGateway(String authorization) {
    String[] lines = authorization.isEmpty() ? new String[0] : new String[] {authorization};
    for (String target : new String[] {"/api/health", "/api/health?deep=1&x=%2F"}) {
      for (String method : new String[] {"GET", "HEAD"}) {
        assertHealthy(RawHttp.send(port, method, target, lines), method, method + " " + target);
      }
      assertNoBodyAfterHead(port, target, lines);
    }
    assertNoUpstreamCalled();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS"})
  @DisplayName("SC-RETRAIT-009 — autre méthode sur /api/health : 404 exact, sans jeton aussi")
  void otherMethodsAreNotFound(String method) {
    assertNotFound(RawHttp.send(port, method, "/api/health"), method, method + " sans jeton");
    assertNotFound(
        RawHttp.send(
            port, method, "/api/health", "{}".getBytes(), FIX.bearer("camille@exemple.fr")),
        method,
        method + " avec jeton");
    assertNoUpstreamCalled();
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-009 — fichier d'amonts disparu après une lecture : /api/health reste 200")
  void healthStaysUpWhenTheFileDisappearsAfterARead() {
    try (LogCapture logs = new LogCapture()) {
      FIX.deleteUpstreamsFile();
      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(
              () -> assertThat(logs.all()).contains("Fichier d'amonts absent ou illisible"));

      assertHealthy(RawHttp.send(port, "GET", "/api/health"), "GET", "après suppression");
    }
    assertNoUpstreamCalled();
  }
}
