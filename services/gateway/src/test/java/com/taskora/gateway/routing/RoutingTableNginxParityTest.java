package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.NginxRoutingOracle;
import com.taskora.gateway.support.TestPorts;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-001 — table de routage nginx ↔ gateway identique sur 100 % du corpus. Le corpus et
 * l'attendu sont GÉNÉRÉS à partir des expressions de frontend/nginx.conf (G-ADR-4) ; chaque clé
 * d'amont est un WireMock distinct, et le test lit dans leurs journaux qui a servi quoi.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RoutingTableNginxParityTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();
  private static final List<String> METHODS = List.of("GET", "POST", "HEAD");

  /** Un seul client pour la classe : chaque HttpClient a son fil de sélection. */
  private static final HttpClient CLIENT = HttpClient.newHttpClient();

  @AfterAll
  static void closeClient() {
    CLIENT.close();
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  private int get(String method, String path) throws Exception {
    TestPorts.requireTestPort(port);
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .header("Authorization", "Bearer " + FIX.tokens.valid("camille@exemple.fr"))
            .build();
    return CLIENT.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
  }

  @Test
  @DisplayName(
      "SC-GW-001 — chaque chemin du corpus généré depuis nginx.conf est servi par l'amont que nginx choisit")
  void everyPathGoesToTheUpstreamNginxWouldPick() throws Exception {
    NginxRoutingOracle oracle = NginxRoutingOracle.load();
    Map<String, String> expected = new TreeMap<>();
    for (String path : oracle.corpus()) {
      for (String method : METHODS) {
        expected.put(method + " " + path, oracle.resolve(method, path));
      }
    }
    for (String call : expected.keySet()) {
      String[] parts = call.split(" ", 2);
      get(parts[0], parts[1]);
    }

    Map<String, Set<String>> servedBy = new TreeMap<>();
    for (String key : GatewayFixture.KEYS) {
      for (LoggedRequest r : FIX.server(key).findAll(WireMock.anyRequestedFor(WireMock.anyUrl()))) {
        servedBy
            .computeIfAbsent(r.getMethod().getName() + " " + r.getUrl(), k -> new HashSet<>())
            .add(key);
      }
    }
    List<String> divergences = new ArrayList<>();
    for (Map.Entry<String, String> e : expected.entrySet()) {
      Set<String> actual = servedBy.getOrDefault(e.getKey(), Set.of());
      boolean ok =
          NginxRoutingOracle.DEFAULT.equals(e.getValue())
              ? actual.isEmpty()
              : actual.equals(Set.of(e.getValue()));
      if (!ok) {
        divergences.add(e.getKey() + " : nginx=" + e.getValue() + " gateway=" + actual);
      }
    }

    assertThat(expected).hasSizeGreaterThan(300);
    assertThat(divergences).as("écarts de routage nginx ↔ gateway").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-GW-001, SC-RETRAIT-007 — limites : /api/notificationsX, trello-files et /api/pushX n'ont aucun service et rendent 404")
  void namedLimitsStayOnDefaultUpstream() throws Exception {
    assertThat(get("GET", "/api/notificationsX")).isEqualTo(404);
    assertThat(get("GET", "/api/boards/1/trello-files/x")).isEqualTo(404);
    assertThat(get("GET", "/api/pushX")).isEqualTo(404);

    assertThat(FIX.totalHits()).as("aucun service n'a reçu ces requêtes").isZero();
  }

  @Test
  @DisplayName("SC-GW-018 — /api/import/trello suit IMPORT_T1_UPSTREAM, lui seul")
  void importTrelloFollowsImportT1() throws Exception {
    get("GET", "/api/import/trello");

    assertThat(
            FIX.server("IMPORT_T1_UPSTREAM").findAll(WireMock.anyRequestedFor(WireMock.anyUrl())))
        .hasSize(1);
    assertThat(FIX.totalHits()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-GW-001, SC-RETRAIT-008 — toutes les méthodes de /api/attachments/{id}/content suivent ATTACHMENT_T1")
  void attachmentContentFollowsT1ForEveryMethod() throws Exception {
    List<String> methods = List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    for (String method : methods) {
      assertThat(get(method, "/api/attachments/3/content")).as(method).isEqualTo(200);
    }

    assertThat(
            FIX.server("ATTACHMENT_T1_UPSTREAM")
                .findAll(WireMock.anyRequestedFor(WireMock.anyUrl())))
        .extracting(r -> r.getMethod().getName())
        .containsExactlyInAnyOrderElementsOf(methods);
    assertThat(FIX.totalHits()).isEqualTo(methods.size());
  }

  @Test
  @DisplayName(
      "SC-GW-001 — IDENTITY_WRITE_FREEZE et TRASH_PURGE_OWNER du fichier sont ignorés (nginx seul les interprète)")
  void nginxOnlyKeysAreIgnored() throws Exception {
    assertThat(get("GET", "/api/me")).isEqualTo(200);
    assertThat(FIX.server("IDENTITY_UPSTREAM").findAll(WireMock.anyRequestedFor(WireMock.anyUrl())))
        .hasSize(1);
  }
}
