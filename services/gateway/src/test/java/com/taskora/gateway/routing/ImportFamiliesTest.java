package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.domain.routing.RouteTable;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-018 — les 6 routes d'import suivent T1 ou T2, commutées séparément ; les voisines non. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ImportFamiliesTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    FIX.writeUpstreams(Map.of());
  }

  private String servedBy(String method, String path) {
    RawHttp.Response r = RawHttp.send(port, method, path, FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  @ParameterizedTest(name = "{0} {1} → {2}")
  @CsvSource({
    "POST, /api/import/trello, IMPORT_T1",
    "POST, /api/import/trello/check, IMPORT_T1",
    "GET, /api/boards/1/trello-files, IMPORT_T2",
    "DELETE, /api/boards/1/trello-files, IMPORT_T2",
    "POST, /api/boards/1/trello-files/transfer, IMPORT_T2",
    "POST, /api/boards/1/trello-files/retry, IMPORT_T2",
    "POST, /api/import, DEFAULT",
    "POST, /api/import/trello/, DEFAULT",
    "POST, /api/import/trello/checkX, DEFAULT",
    "GET, /api/boards/1/trello-files/x, DEFAULT",
    "GET, /api/boards/1/trello-files/, DEFAULT"
  })
  @DisplayName("SC-GW-018 — table de routage : familles d'import et routes voisines")
  void routeTableKnowsImportFamilies(String method, String path, String family) {
    assertThat(RouteTable.resolve(method, path).name()).isEqualTo(family);
  }

  @Test
  @DisplayName("SC-GW-018 — IMPORT_T1_UPSTREAM et IMPORT_T2_UPSTREAM se commutent séparément")
  void importTranchesSwitchSeparately() {
    assertThat(servedBy("POST", "/api/import/trello")).isEqualTo("IMPORT_T1_UPSTREAM");
    assertThat(servedBy("GET", "/api/boards/1/trello-files")).isEqualTo("IMPORT_T2_UPSTREAM");

    FIX.writeUpstreams(Map.of("IMPORT_T1_UPSTREAM", FIX.hostPort("BOARD_T4_UPSTREAM")));

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(servedBy("POST", "/api/import/trello/check"))
                .isEqualTo("BOARD_T4_UPSTREAM"));
    assertThat(servedBy("POST", "/api/boards/1/trello-files/retry"))
        .isEqualTo("IMPORT_T2_UPSTREAM");
  }
}
