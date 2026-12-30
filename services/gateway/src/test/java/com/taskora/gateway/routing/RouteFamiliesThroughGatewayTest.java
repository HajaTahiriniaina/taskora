package com.taskora.gateway.routing;

import static com.taskora.gateway.support.GatewayAnswers.assertNotFound;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RouteSamples;
import com.taskora.gateway.support.UpstreamsFiles;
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
 * groupe de routes par la vraie gateway : son service, sa voisine sans service, et l'ancienne clé
 * de tranche sans effet.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RouteFamiliesThroughGatewayTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired UpstreamsFileSource source;

  @BeforeEach
  void nominal() {
    FIX.resetAll();
    FIX.writeUpstreams();
    awaitLimit(false);
  }

  private void awaitLimit(boolean on) {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(source.isOn()).isEqualTo(on));
  }

  private String servedBy(RouteSamples.Sample sample) {
    RawHttp.Response r =
        RawHttp.send(port, sample.method(), sample.path(), FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  static Stream<RouteSamples.Sample> samples() {
    return RouteSamples.ALL.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("samples")
  @DisplayName(
      "SC-BOARD-022, SC-ATTACH-050, SC-ATTACH-059, SC-IMPORT-052 — chaque groupe va à son service")
  void eachSampleGoesToItsService(RouteSamples.Sample sample) {
    assertThat(servedBy(sample)).isEqualTo(sample.service());
    assertThat(FIX.totalHits()).isEqualTo(1);
  }

  static Stream<String> sliceVariables() {
    return UpstreamsFiles.SLICE_VARIABLES.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("sliceVariables")
  @DisplayName(
      "SC-BOARD-022, SC-ATTACH-050, SC-ATTACH-059, SC-IMPORT-052 — une ancienne clé visant un autre service ne déplace aucune route")
  void anOldSliceKeyMovesNothing(String variable) {
    String other =
        variable.startsWith("upstream_import") ? GatewayFixture.IDENTITY : GatewayFixture.IMPORT;
    FIX.writeRaw(
        UpstreamsFiles.withLine(
            UpstreamsFiles.oldFormat("on"),
            variable,
            UpstreamsFiles.line(variable, FIX.hostPort(other))));
    awaitLimit(true);

    RouteSamples.ALL.forEach(
        sample -> assertThat(servedBy(sample)).as(sample.request()).isEqualTo(sample.service()));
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
