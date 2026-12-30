package com.taskora.gateway.routing;

import static com.taskora.gateway.support.GatewayAnswers.assertNotFound;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.application.port.out.UpstreamSettingsSource;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.JavaServices;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RouteSamples;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-BOARD-022, SC-ATTACH-050, SC-ATTACH-059, SC-NOTIF-036, SC-IMPORT-052 — un échantillon par
 * famille par la vraie gateway : la route, sa voisine sans service, et la commutation d'une seule
 * clé.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RouteFamiliesThroughGatewayTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired UpstreamSettingsSource source;

  @BeforeEach
  void nominal() {
    FIX.resetAll();
    FIX.writeUpstreams(Map.of());
    awaitTarget("BOARD_T1_UPSTREAM", FIX.hostPort("BOARD_T1_UPSTREAM"));
    for (String key : RouteSamples.BY_KEY.keySet()) {
      awaitTarget(key, FIX.hostPort(key));
    }
  }

  private void awaitTarget(String key, String hostPort) {
    Family family = JavaServices.family(key);
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(source.current().hostPort(family)).isEqualTo(hostPort));
  }

  private String servedBy(String sample) {
    String[] call = sample.split(" ");
    RawHttp.Response r = RawHttp.send(port, call[0], call[1], FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  static Stream<String> routedKeys() {
    return GatewayFixture.KEYS.stream().filter(RouteSamples.BY_KEY::containsKey);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("routedKeys")
  @DisplayName(
      "SC-BOARD-022, SC-ATTACH-050, SC-ATTACH-059, SC-IMPORT-052 — commuter une clé ne déplace que ses routes")
  void switchingOneKeyMovesItsRoutesOnly(String key) {
    String other = "ATTACHMENT_T4_UPSTREAM";
    FIX.writeUpstreams(Map.of(key, FIX.hostPort(other)));
    awaitTarget(key, FIX.hostPort(other));

    RouteSamples.BY_KEY.forEach((k, sample) ->
        assertThat(servedBy(sample)).as(sample).isEqualTo(k.equals(key) ? other : k));
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
    "GET, /api/me/x",
    "GET, /api/boardsX",
    "GET, /api/cards/1/move/x",
    "PATCH, /api/labels/1/x",
    "DELETE, /api/comments/1/x",
    "DELETE, /api/trash/users/1",
    "POST, /api/attachments/1/contentX",
    "POST, /api/uploadsX",
    "GET, /api/attachments/1/previewX",
    "GET, /api/notificationsX",
    "GET, /api/pushX",
    "POST, /api/import/trelloX",
    "GET, /api/boards/1/trello-filesX",
    "POST, /api/internal/notifications",
    "POST, /api/internal/storage/inspect"
  })
  @DisplayName(
      "SC-BOARD-022, SC-ATTACH-050, SC-ATTACH-059, SC-NOTIF-036, SC-IMPORT-052 — voisine : 404, aucun amont")
  void neighbourIsNotFound(String method, String path) {
    assertNotFound(
        RawHttp.send(port, method, path, FIX.bearer("camille@exemple.fr")),
        method,
        method + " " + path);
    assertThat(FIX.totalHits()).isZero();
  }
}
