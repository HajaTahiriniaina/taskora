package com.taskora.identity.security;

import static com.taskora.identity.support.BodylessRequest.FORM;
import static com.taskora.identity.support.BodylessRequest.HUGE;
import static com.taskora.identity.support.BodylessRequest.MULTIPART;
import static com.taskora.identity.support.BodylessRequest.UNDER_MULTIPART_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.IdentityServiceApplication;
import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.BodylessRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** A18 (27/12/2026) : aucun corps n'est lu avant l'authentification. */
@SpringBootTest(
    classes = IdentityServiceApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BodyNotReadBeforeAuthIT extends ApiTestBase {
  @LocalServerPort private int port;

  static Stream<Arguments> unknownPathRequests() {
    return Stream.of(
        Arguments.of("PUT", "/nimporte"),
        Arguments.of("DELETE", "/nimporte"),
        Arguments.of("PUT", "/api/nimporte"),
        Arguments.of("DELETE", "/api/me"));
  }

  static Stream<Arguments> publicAuthRequests() {
    List<Arguments> out = new ArrayList<>();
    for (long length : new long[] {UNDER_MULTIPART_LIMIT, HUGE}) {
      for (String path : List.of("/api/auth/login", "/api/auth/register")) {
        out.add(Arguments.of(path, length));
      }
    }
    return out.stream();
  }

  /** Chemins qui atteignent la DispatcherServlet sans jeton : /error et refus du pare-feu. */
  static Stream<Arguments> multipartWithoutToken() {
    List<Arguments> out = new ArrayList<>();
    for (long length : new long[] {UNDER_MULTIPART_LIMIT, HUGE}) {
      for (String path : List.of("/error", "/api/me;x=1", "/api/auth/login;x=1", "//api/me")) {
        out.add(Arguments.of(path, length));
      }
    }
    return out.stream();
  }

  @ParameterizedTest(name = "PATCH /api/me ({0} octets annoncés)")
  @ValueSource(longs = {UNDER_MULTIPART_LIMIT, HUGE})
  @DisplayName("SC-IDENT-035 A18 PATCH /api/me urlencodé sans jeton : 401 sans lire le corps")
  void patchMeFormNeverRead(long length) {
    assertThat(BodylessRequest.status(port, "PATCH", "/api/me", BodylessRequest.JSON, length))
        .as("témoin JSON")
        .isEqualTo(401);

    assertThat(BodylessRequest.status(port, "PATCH", "/api/me", FORM, length))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(401);
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("unknownPathRequests")
  @DisplayName("SC-IDENT-035 A18 PUT/DELETE urlencodés sans jeton : même statut que le témoin JSON")
  void formBodyNeverRead(String method, String path) {
    int json = BodylessRequest.status(port, method, path, BodylessRequest.JSON, HUGE);
    assertThat(json).as("témoin JSON").isIn(401, 404, 405);

    assertThat(BodylessRequest.status(port, method, path, FORM, HUGE))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(json);
  }

  @ParameterizedTest(name = "POST {0} ({1} octets annoncés)")
  @MethodSource("publicAuthRequests")
  @DisplayName("SC-IDENT-035 A18 multipart sur login et register : 413 sans lire le corps")
  void multipartOnPublicAuthRoutes(String path, long length) {
    assertThat(BodylessRequest.status(port, "POST", path, MULTIPART, length))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(413);
  }

  @ParameterizedTest(name = "POST /api/me ({0} octets annoncés)")
  @ValueSource(longs = {UNDER_MULTIPART_LIMIT, HUGE})
  @DisplayName("SC-IDENT-035 A18 multipart sans jeton sur /api/me : 401 sans lire le corps")
  void multipartOnProtectedRoute(long length) {
    assertThat(BodylessRequest.status(port, "POST", "/api/me", MULTIPART, length)).isEqualTo(401);
  }

  @ParameterizedTest(name = "POST {0} ({1} octets annoncés)")
  @MethodSource("multipartWithoutToken")
  @DisplayName("SC-IDENT-035 A18 multipart sur /error et chemin refusé : le corps n'est pas lu")
  void multipartOnPathsReachedWithoutToken(String path, long length) {
    int json = BodylessRequest.status(port, "POST", path, BodylessRequest.JSON, length);
    assertThat(json).as("témoin JSON").isNotZero();

    assertThat(BodylessRequest.status(port, "POST", path, MULTIPART, length))
        .as("statut identique au témoin (0 : le service attend le corps)")
        .isEqualTo(json);
  }
}
