package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.TrelloSimulator;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-IMPORT-037 — 401 au format Lexik, identique à notification-service ; tout le reste 404. */
class ImportAuthIT extends ImportWebTestBase {

  private HttpResponse<String> post(String path, @Nullable String authorization) {
    HttpRequest.Builder builder = request(path);
    if (authorization != null) {
      builder.header("Authorization", authorization);
    }
    if (IMPORT.equals(path)) {
      builder
          .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
          .POST(
              HttpRequest.BodyPublishers.ofByteArray(
                  multipart("file", "e.json", Exports.bytes(Exports.oneCard()))));
    } else {
      builder
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString("{}"));
    }
    return send(builder.build());
  }

  private void assertUnauthorized(@Nullable String authorization, String message) {
    for (String path : List.of(IMPORT, CHECK)) {
      HttpResponse<String> r = post(path, authorization);
      assertThat(r.statusCode()).as("%s : %s", path, r.body()).isEqualTo(401);
      Map<String, Object> expected = new LinkedHashMap<>();
      expected.put("code", 401);
      expected.put("message", message);
      assertThat(json(r)).isEqualTo(JSON.valueToTree(expected));
      assertThat(r.headers().firstValue("WWW-Authenticate")).contains("Bearer");
      assertThat(r.headers().firstValue("Content-Type")).contains("application/json");
      assertThat(r.headers().firstValue("Cache-Control")).contains("no-cache, private");
    }
    assertThat(BOARD.connections()).isZero();
    assertThat(TrelloSimulator.SERVER.getAllServeEvents()).isEmpty();
  }

  static Stream<String> noToken() {
    return Stream.of("", "Bearer", "Bearer ", "Basic YWxpY2U6eA==", "Token abc", "Bearer a b");
  }

  @Test
  @DisplayName("SC-IMPORT-037 — sans en-tête Authorization : 401 « JWT Token not found »")
  void anonymous() {
    assertUnauthorized(null, "JWT Token not found");
  }

  @ParameterizedTest(name = "Authorization: \"{0}\"")
  @MethodSource("noToken")
  @DisplayName("SC-IMPORT-037 — Basic, Bearer vide ou mal formé : 401 « JWT Token not found »")
  void malformedHeader(String authorization) {
    assertUnauthorized(authorization, "JWT Token not found");
  }

  private static Arguments token(String what, Supplier<String> token, String message) {
    return Arguments.of(what, token, message);
  }

  static Stream<Arguments> rejectedTokens() {
    return Stream.of(
        token("expiré", () -> Jwt.expired(ALICE), "Expired JWT Token"),
        token("signature altérée", () -> Jwt.tampered(ALICE), "Invalid JWT Token"),
        token("autre clé", () -> Jwt.signedByOtherKey(ALICE), "Invalid JWT Token"),
        token("alg none", () -> Jwt.algNone(ALICE), "Invalid JWT Token"),
        token("charabia", () -> "pas.un.jeton", "Invalid JWT Token"),
        token("sans point", () -> "abc", "Invalid JWT Token"),
        token("compte inconnu", Jwt::unknownUser, "Invalid credentials."),
        token("uid d'un autre compte", () -> Jwt.identity(ALICE, 7002), "Invalid JWT Token"));
  }

  @ParameterizedTest(name = "{0} → {2}")
  @MethodSource("rejectedTokens")
  @DisplayName("SC-IMPORT-037 — jeton refusé : 401 Lexik exact, ni board ni Trello")
  void rejected(String what, Supplier<String> token, String message) {
    assertUnauthorized("Bearer " + token.get(), message);
  }

  @Test
  @DisplayName("SC-IMPORT-037 — compte supprimé entre deux requêtes : 401 dès la suivante")
  void deletedAccount() {
    String token = Jwt.symfony("zoe@web-it.exemple.test");
    assertThat(post(CHECK, "Bearer " + token).statusCode()).isEqualTo(400);
    ImportDatabase.rootExecute(List.of("DELETE FROM taskora.`user` WHERE id = 7004"));
    assertUnauthorized("Bearer " + token, "Invalid credentials.");
  }

  @Test
  @DisplayName("SC-IMPORT-037 — jetons de Symfony et d'identity, préfixe « bearer » : acceptés")
  void bothIssuers() {
    for (String authorization :
        List.of(
            "Bearer " + Jwt.symfony(ALICE),
            "Bearer " + Jwt.identity(ALICE, (int) ALICE_ID),
            "bearer " + Jwt.symfony(ALICE))) {
      HttpResponse<String> r = post(IMPORT, authorization);
      assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    }
  }

  @Test
  @DisplayName("SC-IMPORT-037 — le 401 est rendu sans lire le corps")
  void bodyNotRead() {
    long start = System.nanoTime();
    String response = rawResponse(rawUpload(null, 20_000_000L, new byte[0]));
    assertThat(response).startsWith("HTTP/1.1 401");
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
  }

  static Stream<Arguments> otherPaths() {
    return Stream.of(
        Arguments.of("POST", "/internal/imports/trello"),
        Arguments.of("POST", "/internal/invitations/claim"),
        Arguments.of("GET", "/api/boards/1/trello-files"),
        Arguments.of("POST", "/api/boards/1/trello-files/transfer"),
        Arguments.of("POST", "/api/boards/1/trello-files/retry"),
        Arguments.of("DELETE", "/api/boards/1/trello-files"),
        Arguments.of("POST", "/api/import/trello/x"),
        Arguments.of("POST", "/api/import/trellox"),
        Arguments.of("GET", "/api/import"),
        Arguments.of("GET", "/actuator/health/x/y"),
        Arguments.of("GET", "/actuator/env"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("otherPaths")
  @DisplayName("SC-IMPORT-037 — tout autre chemin : 404 JSON, avec ou sans jeton")
  void otherPathsAreNotFound(String method, String path) {
    for (String token : new String[] {null, token()}) {
      HttpRequest.Builder builder =
          request(path).method(method, HttpRequest.BodyPublishers.noBody());
      if (token != null) {
        builder.header("Authorization", "Bearer " + token);
      }
      HttpResponse<String> r = send(builder.build());
      assertThat(r.statusCode()).as(r.body()).isEqualTo(404);
      assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
      assertThat(r.headers().firstValue("WWW-Authenticate")).isEmpty();
    }
  }
}
