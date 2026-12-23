package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.NOTIFICATION;
import static com.taskora.notification.compat.NotifCompatStack.SYMFONY;
import static com.taskora.notification.compat.NotifCompatStack.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.T3MirrorSeed.Case;
import com.taskora.notification.compat.T3MirrorSeed.Effect;
import io.restassured.response.Response;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-NOTIF-026 (critique) — miroir de {@code POST /internal/notifications} : Symfony ({@code
 * api:80}) contre notification-service ({@code notification:8080}), appelés directement, même base
 * de la pile jetable (passe A3 de docs/ci/requests/notification-t3.md). EN9 est la seule
 * divergence.
 */
@Tag("compat")
class T3MirrorCompatibilityTest {
  static T3MirrorSeed seed;

  @BeforeAll
  static void seedStack() {
    seed = T3MirrorSeed.seed();
  }

  static Stream<Case> compared() {
    return T3MirrorSeed.corpus().stream().filter(Case::compared);
  }

  static Stream<Case> divergent() {
    return T3MirrorSeed.corpus().stream().filter(c -> !c.compared());
  }

  private static Map<String, String> headers(Response r) {
    Map<String, String> h = new LinkedHashMap<>();
    r.getHeaders().forEach(x -> h.put(x.getName().toLowerCase(Locale.ROOT), x.getValue()));
    Map<String, String> out = new LinkedHashMap<>();
    String type = h.get("content-type");
    out.put("content-type", type == null ? null : HeaderNormalizer.compactSemicolons(type));
    out.put("cache-control", h.get("cache-control"));
    out.put("www-authenticate", h.get("www-authenticate"));
    return out;
  }

  private static void assertAnswer(String who, Case c, Response r) {
    assertThat(r.statusCode())
        .as("%s, %s : statut ; corps %s", c.label(), who, r.asString())
        .isEqualTo(c.status());
    String field = c.status() == 200 ? "created" : "error";
    assertThat(json(r).size()).isEqualTo(1);
    assertThat(json(r).path(field).asString()).as("%s, %s", c.label(), who).isEqualTo(c.expected());
  }

  @ParameterizedTest(name = "{index}")
  @MethodSource("compared")
  @DisplayName(
      "SC-NOTIF-026 mêmes statut, en-têtes, corps, notifications, reçu et file que Symfony")
  void same(Case c) {
    Effect symfony = seed.play(SYMFONY, c);
    Effect service = seed.play(NOTIFICATION, c);

    assertAnswer("Symfony", c, symfony.response());
    assertAnswer("notification-service", c, service.response());
    assertThat(headers(service.response()))
        .as("%s : en-têtes", c.label())
        .isEqualTo(headers(symfony.response()));
    assertThat(symfony.notifications()).as("%s : Symfony", c.label()).hasSize(c.created());
    assertThat(service.notifications())
        .as("%s : notifications", c.label())
        .isEqualTo(symfony.notifications());
    assertThat(T3MirrorSeed.closeInTime(service.createdAt(), symfony.createdAt()))
        .as("%s : created_at à la même heure murale", c.label())
        .isTrue();
    assertThat(service.receipts()).as("%s : reçu", c.label()).isEqualTo(symfony.receipts());
    assertQueue(c, service);
  }

  /** Symfony garde ses bannières en mémoire : la file Java est comparée à la charge attendue. */
  private static void assertQueue(Case c, Effect service) {
    boolean configured = seed.pushConfigured(NOTIFICATION);
    assertThat(configured)
        .as("Web Push configuré de la même façon des deux côtés")
        .isEqualTo(seed.pushConfigured(SYMFONY));
    assertThat(service.payloads()).as("%s : file", c.label()).hasSize(configured ? c.created() : 0);
    for (int i = 0; i < service.payloads().size(); i++) {
      assertThat(NotifCompatStack.JSON.readValue(service.payloads().get(i), Map.class))
          .as("%s : charge %d", c.label(), i)
          .isEqualTo(seed.expectedPayload(service.notifications().get(i)));
    }
  }

  @ParameterizedTest(name = "{index}")
  @MethodSource("divergent")
  @DisplayName(
      "SC-NOTIF-026 divergence EN9 : Symfony accepte (le saut de ligne est perdu à l'écriture),"
          + " notification-service répond 400 et n'écrit rien")
  void namedDivergence(Case c) {
    Effect symfony = seed.play(SYMFONY, c);
    Effect service = seed.play(NOTIFICATION, c);

    // Observé sur la pile (le contrat annonce 500) : MariaDB tronque le saut de ligne du CHAR(36).
    assertThat(symfony.response().statusCode()).as("%s : Symfony", c.label()).isEqualTo(200);
    assertThat(symfony.response().asString()).isEqualTo("{\"created\":1}");
    assertThat(symfony.notifications()).hasSize(1);
    assertAnswer("notification-service", c, service.response());
    assertThat(service.notifications()).isEmpty();
    assertThat(service.receipts()).isEmpty();
    assertThat(service.payloads()).isEmpty();
  }
}
