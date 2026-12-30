package com.taskora.gateway.cors;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.RawHttp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** En-têtes CORS attendus ou interdits (gateway.yaml, G-ADR-17). */
final class CorsAssertions {
  static final String ANDROID = "https://localhost";
  static final String IOS = "capacitor://localhost";
  static final List<String> ALLOWED = List.of(ANDROID, IOS);

  private CorsAssertions() {}

  static String origin(String value) {
    return "Origin: " + value;
  }

  /** Éléments des en-têtes de ce nom, toutes lignes confondues, en minuscules. */
  static List<String> tokens(RawHttp.Response r, String name) {
    List<String> tokens = new ArrayList<>();
    for (String value : r.headers(name)) {
      for (String token : value.split(",")) {
        tokens.add(token.strip().toLowerCase(Locale.ROOT));
      }
    }
    return tokens;
  }

  /** Réponse autre qu'un pré-contrôle, pour une origine de la liste (SC-MOB-002). */
  static void assertCors(RawHttp.Response r, String origin) {
    assertThat(r.headers("Access-Control-Allow-Origin")).as("ACAO").containsExactly(origin);
    assertThat(tokens(r, "Vary")).as("Vary").containsOnlyOnce("origin");
    assertThat(r.headers("Access-Control-Expose-Headers"))
        .as("Expose-Headers, une ligne")
        .hasSize(1);
    assertThat(tokens(r, "Access-Control-Expose-Headers"))
        .as("Expose-Headers")
        .containsExactlyInAnyOrder("etag", "retry-after");
    assertThat(r.headers("Access-Control-Allow-Credentials")).as("Allow-Credentials").isEmpty();
  }

  static void assertNoCors(RawHttp.Response r) {
    assertThat(r.headers())
        .extracting(h -> h[0].toLowerCase(Locale.ROOT))
        .noneMatch(name -> name.startsWith("access-control-"));
    assertThat(tokens(r, "Vary")).as("Vary").doesNotContain("origin");
  }

  /** Pré-contrôle accepté (SC-MOB-001). */
  static void assertPreflight(RawHttp.Response r, String origin) {
    assertThat(r.status()).as("statut").isEqualTo(204);
    assertThat(r.body()).as("corps").isEmpty();
    assertThat(r.headers("Transfer-Encoding")).isEmpty();
    assertThat(r.headers("Access-Control-Allow-Origin")).as("ACAO").containsExactly(origin);
    assertThat(r.headers("Access-Control-Allow-Methods")).as("Allow-Methods, une ligne").hasSize(1);
    assertThat(tokens(r, "Access-Control-Allow-Methods"))
        .containsExactlyInAnyOrder("get", "head", "post", "put", "patch", "delete");
    assertThat(r.headers("Access-Control-Allow-Headers")).as("Allow-Headers, une ligne").hasSize(1);
    assertThat(tokens(r, "Access-Control-Allow-Headers"))
        .containsExactlyInAnyOrder(
            "authorization", "content-type", "idempotency-key", "if-match", "if-none-match");
    assertThat(tokens(r, "Vary")).as("Vary").contains("origin");
    assertThat(r.headers("Access-Control-Allow-Credentials")).as("Allow-Credentials").isEmpty();
  }

  /**
   * Même réponse : statut, en-têtes (hors {@code Date}) et corps. {@code Retry-After} est un compte
   * à rebours : une seconde d'écart est admise entre deux appels.
   */
  static void assertSame(RawHttp.Response actual, RawHttp.Response reference) {
    assertThat(actual.status()).as("statut").isEqualTo(reference.status());
    assertThat(comparable(actual))
        .as("en-têtes")
        .containsExactlyInAnyOrderElementsOf(comparable(reference));
    assertThat(actual.body()).as("corps").isEqualTo(reference.body());
    if (reference.hasHeader("Retry-After")) {
      assertThat(Long.parseLong(actual.header("Retry-After")))
          .isBetween(
              Long.parseLong(reference.header("Retry-After")) - 1,
              Long.parseLong(reference.header("Retry-After")));
    }
  }

  private static List<String> comparable(RawHttp.Response r) {
    return r.headers().stream()
        .filter(h -> !h[0].equalsIgnoreCase("Date") && !h[0].equalsIgnoreCase("Retry-After"))
        .map(h -> h[0].toLowerCase(Locale.ROOT) + ": " + h[1])
        .toList();
  }
}
