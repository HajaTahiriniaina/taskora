package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.domain.routing.RouteTable;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.UpstreamsFiles;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-018 — les 6 routes d'import vont à import-service ; les voisines non. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ImportFamiliesTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired UpstreamsFileSource source;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    FIX.writeUpstreams();
  }

  private String servedBy(String method, String path) {
    RawHttp.Response r = RawHttp.send(port, method, path, FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  @ParameterizedTest(name = "{0} {1} → {2}")
  @CsvSource({
    "POST, /api/import/trello, IMPORT",
    "POST, /api/import/trello/check, IMPORT",
    "GET, /api/boards/1/trello-files, IMPORT",
    "DELETE, /api/boards/1/trello-files, IMPORT",
    "POST, /api/boards/1/trello-files/transfer, IMPORT",
    "POST, /api/boards/1/trello-files/retry, IMPORT",
    "POST, /api/import, DEFAULT",
    "POST, /api/import/trello/, DEFAULT",
    "POST, /api/import/trello/checkX, DEFAULT",
    "GET, /api/boards/1/trello-files/x, DEFAULT",
    "GET, /api/boards/1/trello-files/, DEFAULT"
  })
  @DisplayName("SC-GW-018 — table de routage : routes d'import et routes voisines")
  void routeTableKnowsImportFamilies(String method, String path, String family) {
    assertThat(RouteTable.resolve(method, path).name()).isEqualTo(family);
  }

  @Test
  @DisplayName("SC-GW-018 — les anciennes clés d'import du fichier ne déplacent aucune route")
  void oldImportKeysMoveNothing() {
    FIX.writeRaw(
        UpstreamsFiles.oldFormat(
            "on",
            v ->
                UpstreamsFiles.line(
                    v,
                    v.startsWith("upstream_import")
                        ? FIX.hostPort(GatewayFixture.BOARD)
                        : UpstreamsFiles.serviceOf(v))));
    await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(source.isOn()).isTrue());

    assertThat(servedBy("POST", "/api/import/trello/check")).isEqualTo("IMPORT");
    assertThat(servedBy("POST", "/api/boards/1/trello-files/retry")).isEqualTo("IMPORT");
  }
}
