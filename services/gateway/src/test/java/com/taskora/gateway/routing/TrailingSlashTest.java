package com.taskora.gateway.routing;

import static com.taskora.gateway.support.GatewayAnswers.assertNotFound;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.TargetRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-RETRAIT-007 — barre finale : 404 avec jeton, 401 sans ; notifications et push inchangés. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TargetRecorder.class)
class TrailingSlashTest {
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

  private void assertRefusedWithoutToken(String target) {
    RawHttp.Response r = RawHttp.send(port, "GET", target);

    assertThat(r.status()).as(target).isEqualTo(401);
    assertThat(r.bodyText()).isEqualTo("{\"code\":401,\"message\":\"JWT Token not found\"}");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/api/boards/",
        "/api/boards/1/",
        "/api/boards/1/lists/",
        "/api/cards/1/",
        "/api/cards/1/comments/",
        "/api/trash/boards/",
        "/api/me/",
        "/api/uploads/",
        "/api/attachments/1/content/",
        "/api/attachments/1/preview/",
        "/api/import/trello/",
        "/api/import/trello/check/",
        "/api/boards/1/trello-files/"
      })
  @DisplayName("SC-RETRAIT-007 — barre finale : 404 exact avec jeton, 401 sans, aucun amont")
  void trailingSlashIsNotAService(String target) {
    assertRefusedWithoutToken(target);
    for (String method : new String[] {"GET", "POST"}) {
      assertNotFound(
          RawHttp.send(port, method, target, FIX.bearer("camille@exemple.fr")),
          method,
          method + " " + target);
    }
    assertThat(recorder.targets()).isEmpty();
    assertThat(FIX.totalHits()).isZero();
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({
    "/api/notifications/, NOTIFICATION_T1_UPSTREAM",
    "/api/push/, NOTIFICATION_T2_UPSTREAM"
  })
  @DisplayName("SC-RETRAIT-007 — /api/notifications/ et /api/push/ restent relayés à notification")
  void notificationTrailingSlashIsStillRelayed(String target, String key) {
    assertRefusedWithoutToken(target);

    assertThat(RawHttp.send(port, "GET", target, FIX.bearer("camille@exemple.fr")).bodyText())
        .isEqualTo(key);
    assertThat(FIX.totalHits()).isEqualTo(1);
  }
}
