package com.taskora.notification.security;

import static com.taskora.notification.support.BodylessRequest.FORM;
import static com.taskora.notification.support.BodylessRequest.HUGE;
import static com.taskora.notification.support.BodylessRequest.MULTIPART;
import static com.taskora.notification.support.BodylessRequest.UNDER_MULTIPART_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.BodylessRequest;
import com.taskora.notification.support.NotificationWebTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** A18 (27/12/2026, constat M3) : aucun corps n'est attendu avant l'authentification. */
class BodyNotReadBeforeAuthIT extends NotificationWebTestBase {

  static Stream<Arguments> notificationFormRequests() {
    return Stream.of(
        Arguments.of("DELETE", "/api/notifications/1"),
        Arguments.of("DELETE", "/api/notifications/read-all"),
        Arguments.of("DELETE", "/api/notifications/unread-count"));
  }

  static Stream<Arguments> pushFormRequests() {
    return Stream.of(
        Arguments.of("DELETE", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/devices/1"));
  }

  static Stream<Arguments> internalFormRequests() {
    List<Arguments> out = new ArrayList<>();
    for (String method : List.of("PUT", "PATCH", "DELETE")) {
      for (String path : List.of("/internal/notifications", "/internal/nimporte")) {
        out.add(Arguments.of(method, path));
      }
    }
    return out.stream();
  }

  /** PUT et PATCH ne sont servis par aucune route publique : 405 avant l'authentification. */
  static Stream<Arguments> unservedFormRequests() {
    List<Arguments> out = new ArrayList<>();
    for (String method : List.of("PUT", "PATCH")) {
      for (String path :
          List.of("/api/notifications/1", "/api/push/subscriptions", "/api/push/devices/1")) {
        out.add(Arguments.of(method, path));
      }
    }
    return out.stream();
  }

  static Stream<Arguments> notificationMultipart() {
    return withLengths(
        Arguments.of("POST", "/api/notifications/read-all"),
        Arguments.of("POST", "/api/notifications/1/read"),
        Arguments.of("DELETE", "/api/notifications/1"));
  }

  static Stream<Arguments> pushMultipart() {
    return withLengths(
        Arguments.of("POST", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/subscriptions"),
        Arguments.of("POST", "/api/push/test"),
        Arguments.of("DELETE", "/api/push/devices/1"));
  }

  static Stream<Arguments> internalMultipart() {
    return withLengths(
        Arguments.of("POST", "/internal/notifications"),
        Arguments.of("POST", "/internal/nimporte"));
  }

  /** Chemins qui atteignent la DispatcherServlet sans jeton : /error et chemins refusés. */
  static Stream<Arguments> publicPathsReachedWithoutToken() {
    return withLengths(
        Arguments.of("POST", "/error"),
        Arguments.of("POST", "/nimporte"),
        Arguments.of("POST", "//api/notifications"),
        Arguments.of("POST", "/api/notifications;x=1"));
  }

  static Stream<Arguments> internalPathsReachedWithoutToken() {
    return withLengths(Arguments.of("POST", "/internal/notifications;x=1"));
  }

  private static Stream<Arguments> withLengths(Arguments... requests) {
    List<Arguments> out = new ArrayList<>();
    for (long length : new long[] {UNDER_MULTIPART_LIMIT, HUGE}) {
      for (Arguments request : requests) {
        out.add(Arguments.of(request.get()[0], request.get()[1], length));
      }
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("notificationFormRequests")
  @DisplayName("SC-NOTIF-001 A18 corps urlencodé sans jeton : 401 avec 0 octet de corps envoyé")
  void notificationFormBodyNeverRead(String method, String path) {
    assertUnauthorized(method, path, FORM, HUGE);
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("pushFormRequests")
  @DisplayName("SC-PUSH-008 A18 corps urlencodé sans jeton : 401 avec 0 octet de corps envoyé")
  void pushFormBodyNeverRead(String method, String path) {
    assertUnauthorized(method, path, FORM, HUGE);
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("internalFormRequests")
  @DisplayName("SC-NOTIF-032 A18 /internal sans secret, corps urlencodé : 401 sans lire le corps")
  void internalFormBodyNeverRead(String method, String path) {
    assertUnauthorized(method, path, FORM, HUGE);
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("unservedFormRequests")
  @DisplayName("SC-NOTIF-001 A18 corps urlencodé, méthode non servie : 405 sans lire le corps")
  void unservedMethodFormBodyNeverRead(String method, String path) {
    assertThat(status(method, path, BodylessRequest.JSON, HUGE)).as("témoin JSON").isEqualTo(405);

    assertThat(status(method, path, FORM, HUGE))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(405);
  }

  @ParameterizedTest(name = "{0} {1} ({2} octets annoncés)")
  @MethodSource("notificationMultipart")
  @DisplayName("SC-NOTIF-001 A18 multipart sans jeton sur une route protégée : 401 sans le corps")
  void multipartOnNotificationRoute(String method, String path, long length) {
    assertUnauthorized(method, path, MULTIPART, length);
  }

  @ParameterizedTest(name = "{0} {1} ({2} octets annoncés)")
  @MethodSource("pushMultipart")
  @DisplayName("SC-PUSH-008 A18 multipart sans jeton sur une route protégée : 401 sans le corps")
  void multipartOnPushRoute(String method, String path, long length) {
    assertUnauthorized(method, path, MULTIPART, length);
  }

  @ParameterizedTest(name = "{0} {1} ({2} octets annoncés)")
  @MethodSource("internalMultipart")
  @DisplayName("SC-NOTIF-032 A18 /internal sans secret, multipart : 401 sans lire le corps")
  void multipartOnInternalRoute(String method, String path, long length) {
    assertUnauthorized(method, path, MULTIPART, length);
  }

  @ParameterizedTest(name = "{0} {1} ({2} octets annoncés)")
  @MethodSource("publicPathsReachedWithoutToken")
  @DisplayName("SC-NOTIF-001 A18 multipart sur /error et chemin refusé : le corps n'est pas lu")
  void multipartOnPublicPathReachedWithoutToken(String method, String path, long length) {
    assertSameAsJson(method, path, length);
  }

  @ParameterizedTest(name = "{0} {1} ({2} octets annoncés)")
  @MethodSource("internalPathsReachedWithoutToken")
  @DisplayName("SC-NOTIF-032 A18 multipart sur un chemin interne refusé : le corps n'est pas lu")
  void multipartOnInternalPathReachedWithoutToken(String method, String path, long length) {
    assertSameAsJson(method, path, length);
  }

  private void assertUnauthorized(String method, String path, String contentType, long length) {
    assertThat(status(method, path, BodylessRequest.JSON, length)).as("témoin JSON").isEqualTo(401);

    assertThat(status(method, path, contentType, length))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(401);
  }

  private void assertSameAsJson(String method, String path, long length) {
    int json = status(method, path, BodylessRequest.JSON, length);
    assertThat(json).as("témoin JSON").isNotZero();

    assertThat(status(method, path, MULTIPART, length))
        .as("statut identique au témoin (0 : le service attend le corps)")
        .isEqualTo(json);
  }

  private int status(String method, String path, String contentType, long length) {
    return BodylessRequest.status(port, method, path, contentType, length);
  }
}
