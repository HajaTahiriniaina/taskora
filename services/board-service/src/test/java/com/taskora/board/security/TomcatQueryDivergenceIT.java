package com.taskora.board.security;

import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.support.RawHttp;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import io.restassured.response.Response;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Divergences acceptées avec Symfony sur la chaîne de requête, sur un Tomcat réel (L5) : crochets
 * non encodés et ligne de requête trop longue (U22), chaîne indécodable (U19). Ces tests figent
 * l'existant : un changement de comportement (par exemple {@code
 * server.tomcat.relaxed-query-chars}) demande une nouvelle décision. Les requêtes partent octet
 * pour octet par {@link RawHttp}, avec le jeton d'un membre.
 */
class TomcatQueryDivergenceIT extends T2ApiTestBase {
  private static final int LIST = T2Fixture.LIST_FILTERS;

  /** Les deux routes filtrées : chemin, puis début de chaîne de requête propre à la route. */
  enum Route {
    LIST_CARDS(Paths.listCards(LIST), "?"),
    BOARD_CARDS(Paths.boardCards(T2Fixture.BOARD), "?lists=" + LIST + "&");

    private final String path;
    private final String prefix;

    Route(String path, String prefix) {
      this.path = path;
      this.prefix = prefix;
    }

    String target(String query) {
      return path + prefix + query;
    }
  }

  static Stream<Arguments> rawBrackets() {
    return routesWith("cf[1]=b", "cf[1][]=b", "cf[2301]=acme");
  }

  static Stream<Arguments> undecodable() {
    return routesWith("q=%zz", "q=%", "q=%2", "q=%E9", "q=%FF%FE", "q=%C0%AF", "%zz=x");
  }

  static Stream<Route> routes() {
    return Stream.of(Route.values());
  }

  private static Stream<Arguments> routesWith(String... queries) {
    return routes().flatMap(r -> Stream.of(queries).map(q -> Arguments.of(r, q)));
  }

  private Response normalRead(Route route) {
    return switch (route) {
      case LIST_CARDS -> t2.listCards(owner(), LIST, params());
      case BOARD_CARDS ->
          t2.boardCards(owner(), T2Fixture.BOARD, params("lists", String.valueOf(LIST)));
    };
  }

  /** Refus de Tomcat avant l'application : 400, page HTML, jamais le corps {@code {"error":…}}. */
  private static void assertTomcatRefusal(RawHttp.Reply reply) {
    assertThat(reply.status()).as("statut ; corps = %s", reply.body()).isEqualTo(400);
    assertThat(reply.header("Content-Type")).startsWith("text/html");
    assertThat(reply.body()).contains("HTTP Status 400").doesNotContain("\"error\"");
  }

  @ParameterizedTest(name = "{0} ?{1}")
  @MethodSource("rawBrackets")
  @DisplayName(
      "U22 / L5 (SC-CARD-040) — crochets non encodés : 400 HTML de Tomcat, jamais 5xx, aucune écriture")
  void rawBracketsAreRefusedByTomcat(Route route, String query) {
    assertNoWrites(() -> assertTomcatRefusal(RawHttp.get(port, route.target(query), owner())));
    assertStatus(normalRead(route), 200);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("routes")
  @DisplayName(
      "U22 / L5 (SC-CARD-040) — témoin : mêmes crochets encodés (%5B %5D) sur le même client brut : 200")
  void encodedBracketsAreAccepted(Route route) {
    RawHttp.Reply reply = RawHttp.get(port, route.target("cf%5B2301%5D=acme"), owner());
    assertThat(reply.status()).as("statut ; corps = %s", reply.body()).isEqualTo(200);
    assertThat(reply.header("Content-Type")).startsWith("application/json");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("routes")
  @DisplayName(
      "U22 / L5 (SC-CARD-040) — ligne de requête de plus de 8 Kio : 400 HTML de Tomcat, aucune écriture, le service répond encore 200")
  void requestLineOverEightKibIsRefusedByTomcat(Route route) {
    String tooLong = route.target("q=" + "a".repeat(9000));
    assertNoWrites(() -> assertTomcatRefusal(RawHttp.get(port, tooLong, owner())));
    assertStatus(normalRead(route), 200);
    // témoin : sous le seuil, la même requête est servie ; seule la longueur provoque le refus
    RawHttp.Reply shorter = RawHttp.get(port, route.target("q=" + "a".repeat(5000)), owner());
    assertThat(shorter.status()).as("statut ; corps = %s", shorter.body()).isEqualTo(200);
  }

  @ParameterizedTest(name = "{0} ?{1}")
  @MethodSource("undecodable")
  @DisplayName(
      "U19 / L5 (SC-CARD-040) — chaîne de requête indécodable : 400 JSON {\"error\":\"Paramètre invalide.\"}, aucune écriture")
  void undecodableQueryStringIsAnInvalidParameter(Route route, String query) {
    assertThat(DomainMessages.INVALID_PARAMETER).isEqualTo("Paramètre invalide.");
    assertNoWrites(() -> {
      RawHttp.Reply reply = RawHttp.get(port, route.target(query), owner());
      assertThat(reply.status()).as("statut ; corps = %s", reply.body()).isEqualTo(400);
      assertThat(reply.header("Content-Type")).startsWith("application/json");
      assertThat(json(reply.body()))
          .isEqualTo(JSON.valueToTree(Map.of("error", "Paramètre invalide.")));
    });
    assertStatus(normalRead(route), 200);
  }
}
