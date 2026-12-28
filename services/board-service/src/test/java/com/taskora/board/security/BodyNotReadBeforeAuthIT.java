package com.taskora.board.security;

import static com.taskora.board.support.BodylessRequest.FORM;
import static com.taskora.board.support.BodylessRequest.HUGE;
import static com.taskora.board.support.BodylessRequest.MULTIPART;
import static com.taskora.board.support.BodylessRequest.UNDER_MULTIPART_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.BodylessRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** A18 (27/12/2026) : aucun corps n'est lu avant l'authentification. */
class BodyNotReadBeforeAuthIT extends ApiTestBase {

  static Stream<Arguments> formRequests() {
    return Stream.of(
        Arguments.of("PATCH", "/api/boards/1"),
        Arguments.of("DELETE", "/api/boards/1"),
        Arguments.of("PATCH", "/api/boards/1/members/2"),
        Arguments.of("DELETE", "/api/boards/1/invitations/1"),
        Arguments.of("PATCH", "/api/lists/1"),
        Arguments.of("DELETE", "/api/lists/1"),
        Arguments.of("PATCH", "/api/cards/1"),
        Arguments.of("DELETE", "/api/cards/1"),
        Arguments.of("DELETE", "/api/comments/1"),
        Arguments.of("DELETE", "/api/trash/cards/1"),
        Arguments.of("DELETE", "/api/trash/lists/1"),
        Arguments.of("DELETE", "/api/trash/boards/1"),
        Arguments.of("PATCH", "/api/labels/1"),
        Arguments.of("PATCH", "/api/custom-fields/1"),
        Arguments.of("PUT", "/api/cards/1/custom-fields/1"),
        Arguments.of("PATCH", "/api/checklist/1"),
        Arguments.of("PUT", "/nimporte"));
  }

  static Stream<Arguments> internalRequests() {
    List<Arguments> out = new ArrayList<>();
    for (String method : List.of("PUT", "PATCH", "DELETE")) {
      for (String path :
          List.of(
              "/internal/invitations/claim",
              "/internal/imports/trello",
              "/internal/imports/trello/1/abandon",
              "/internal/nimporte")) {
        out.add(Arguments.of(method, path));
      }
    }
    return out.stream();
  }

  static Stream<Arguments> multipartProtected() {
    List<Arguments> out = new ArrayList<>();
    for (long length : new long[] {UNDER_MULTIPART_LIMIT, HUGE}) {
      for (String path :
          List.of(
              "/api/boards",
              "/api/boards/1/lists",
              "/api/lists/1/cards",
              "/api/cards/1/comments",
              "/api/trash/boards/1/restore",
              "/nimporte",
              "/internal/invitations/claim",
              "/internal/imports/trello",
              "/internal/imports/trello/1/abandon")) {
        out.add(Arguments.of(path, length));
      }
    }
    return out.stream();
  }

  /** Chemins qui atteignent la DispatcherServlet sans jeton : /error et refus du pare-feu. */
  static Stream<Arguments> multipartWithoutToken() {
    List<Arguments> out = new ArrayList<>();
    for (long length : new long[] {UNDER_MULTIPART_LIMIT, HUGE}) {
      for (String path :
          List.of("/error", "/api/boards;x=1", "//api/boards", "/internal/imports/trello;x=1")) {
        out.add(Arguments.of(path, length));
      }
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("formRequests")
  @DisplayName("SC-BOARD-021 A18 corps urlencodé sans jeton : 401 avec 0 octet de corps envoyé")
  void formBodyNeverRead(String method, String path) {
    assertThat(BodylessRequest.status(port, method, path, BodylessRequest.JSON, HUGE))
        .as("témoin JSON")
        .isEqualTo(401);

    assertThat(BodylessRequest.status(port, method, path, FORM, HUGE))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(401);
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("internalRequests")
  @DisplayName("SC-BOARD-021 A18 /internal sans secret, corps urlencodé : 401 sans lire le corps")
  void internalFormBodyNeverRead(String method, String path) {
    assertThat(BodylessRequest.status(port, method, path, BodylessRequest.JSON, HUGE))
        .as("témoin JSON")
        .isEqualTo(401);

    assertThat(BodylessRequest.status(port, method, path, FORM, HUGE))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(401);
  }

  @ParameterizedTest(name = "POST {0} ({1} octets annoncés)")
  @MethodSource("multipartProtected")
  @DisplayName(
      "SC-BOARD-021 A18 multipart sans jeton sur une route protégée : 401 sans lire le corps")
  void multipartOnProtectedRoute(String path, long length) {
    assertThat(BodylessRequest.status(port, "POST", path, MULTIPART, length))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(401);
  }

  @ParameterizedTest(name = "POST {0} ({1} octets annoncés)")
  @MethodSource("multipartWithoutToken")
  @DisplayName("SC-BOARD-021 A18 multipart sur /error et chemin refusé : le corps n'est pas lu")
  void multipartOnPathsReachedWithoutToken(String path, long length) {
    int json = BodylessRequest.status(port, "POST", path, BodylessRequest.JSON, length);
    assertThat(json).as("témoin JSON").isNotZero();

    assertThat(BodylessRequest.status(port, "POST", path, MULTIPART, length))
        .as("statut identique au témoin (0 : le service attend le corps)")
        .isEqualTo(json);
  }
}
