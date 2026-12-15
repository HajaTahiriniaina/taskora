package com.taskora.notification.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import com.taskora.notification.support.Browser;
import com.taskora.notification.support.NotificationContextTestBase;
import com.taskora.notification.support.PhpOracle;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.VapidJwt;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-NOTIF-014 (critique) — rapport d'envoi contre un service push simulé (WireMock HTTPS), atteint
 * par les beans de test du résolveur DNS et du {@code SSLContext}. Aucun service push réel.
 */
@Import({PushServiceSimulator.Beans.class, PushGatewayIT.FixedClock.class})
@ExtendWith(OutputCaptureExtension.class)
class PushGatewayIT extends NotificationContextTestBase {
  private static final byte[] PAYLOAD =
      "{\"title\":\"Taskora\",\"body\":\"é\"}".getBytes(StandardCharsets.UTF_8);
  private static final Browser BROWSER = Browser.create();

  /** Horloge du contexte de test : les dates de Retry-After sont passées ou lointaines. */
  @TestConfiguration
  static class FixedClock {
    @Bean
    @Primary
    Clock testClock() {
      return Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
    }
  }

  @Autowired PushGatewayPort gateway;

  @DynamicPropertySource
  static void contextProperties(DynamicPropertyRegistry r) {
    registerProperties(r, Map.of());
  }

  @BeforeEach
  void reset() {
    PushServiceSimulator.SERVER.resetAll();
    PushServiceSimulator.RESOLVED.clear();
    PushServiceSimulator.SLOW_RESOLUTIONS_DONE.set(0);
  }

  private static PushTarget target(long id, String endpoint) {
    return new PushTarget(id, endpoint, BROWSER.p256dh(), BROWSER.auth());
  }

  private static PushTarget at(long id, String host, String path) {
    return target(id, "https://" + host + path);
  }

  private PushResult send(PushTarget target) {
    return gateway.send(target, PAYLOAD, Duration.ofSeconds(86_400), Urgency.NORMAL);
  }

  private static void stub(String path, int status) {
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathEqualTo(path)).willReturn(aResponse().withStatus(status)));
  }

  private static List<LoggedRequest> requests() {
    return PushServiceSimulator.SERVER.findAll(anyRequestedFor(anyUrl()));
  }

  private static String warnings(CapturedOutput output) {
    return output
        .getAll()
        .lines()
        .filter(l -> l.contains("WARN"))
        .collect(Collectors.joining("\n"));
  }

  @ParameterizedTest
  @ValueSource(ints = {200, 201, 202})
  @DisplayName("SC-NOTIF-014 2xx : succès")
  void delivered(int status) {
    stub("/fcm/send/ok", status);
    assertThat(send(at(1, PushServiceSimulator.FCM, "/fcm/send/ok")))
        .isEqualTo(new PushResult.Delivered());
    assertThat(requests()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-014 requête envoyée : POST, en-têtes comme web-push, VAPID vérifiable, corps"
          + " déchiffrable")
  void request() {
    stub("/fcm/send/req", 201);
    send(at(2, PushServiceSimulator.FCM, "/fcm/send/req"));
    LoggedRequest r = requests().getFirst();
    assertThat(r.getMethod().getName()).isEqualTo("POST");
    assertThat(r.getHeader("Host")).startsWith(PushServiceSimulator.FCM);
    var php =
        PhpOracle.results("t0-webpush.json").stream()
            .filter(c -> !PhpOracle.threw(c))
            .findFirst()
            .orElseThrow()
            .get("value")
            .get("headers");
    for (String name : List.of("Content-Type", "Content-Encoding", "TTL", "Urgency")) {
      assertThat(r.getHeader(name)).as(name).isEqualTo(php.get(name).asString());
    }
    assertThat(r.getHeader("Content-Length")).isEqualTo(Integer.toString(r.getBody().length));
    assertThat(r.containsHeader("Topic")).isFalse();
    assertThat(r.containsHeader("Crypto-Key")).isFalse();
    VapidJwt jwt = VapidJwt.parse(r.getHeader("Authorization"));
    assertThat(jwt.k()).isEqualTo(Sentinels.VAPID.publicKey());
    assertThat(jwt.verifies(Sentinels.VAPID.publicKey())).isTrue();
    assertThat(jwt.claims())
        .contains("\"aud\":\"https://fcm.googleapis.com\"")
        .contains("\"sub\":\"" + Sentinels.SUBJECT + "\"");
    assertThat(BROWSER.decrypt(r.getBody()).payload()).isEqualTo(PAYLOAD);
  }

  @Test
  @DisplayName("SC-NOTIF-014 TTL et Urgency transmis tels que demandés")
  void ttlAndUrgency() {
    stub("/ttl", 201);
    gateway.send(
        at(3, PushServiceSimulator.APPLE, "/ttl"), PAYLOAD, Duration.ofSeconds(120), Urgency.LOW);
    assertThat(requests().getFirst().getHeader("TTL")).isEqualTo("120");
    assertThat(requests().getFirst().getHeader("Urgency")).isEqualTo("low");
  }

  @ParameterizedTest
  @ValueSource(ints = {404, 410})
  @DisplayName("SC-NOTIF-014 404 et 410 : expiré, rejouable sans erreur")
  void expired(int status) {
    stub("/gone", status);
    PushTarget t = at(4, PushServiceSimulator.WINDOWS, "/gone");
    assertThat(send(t)).isEqualTo(new PushResult.Expired(status));
    assertThat(send(t)).isEqualTo(new PushResult.Expired(status));
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 403, 413, 429, 500, 502, 503})
  @DisplayName(
      "SC-NOTIF-014 autres 4xx et 5xx : refusé, un seul appel, journal avec code, hôte et id")
  void refused(int status, CapturedOutput output) {
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathEqualTo("/fcm/send/" + Sentinels.ENDPOINT_PATH))
            .willReturn(aResponse().withStatus(status).withHeader("Retry-After", "1")));
    assertThat(
            send(
                at(
                    41_000 + status,
                    PushServiceSimulator.FCM,
                    "/fcm/send/" + Sentinels.ENDPOINT_PATH)))
        .isEqualTo(
            status == 429 || status == 503
                ? new PushResult.Refused(status, Optional.of(Duration.ofSeconds(1)))
                : new PushResult.Refused(status));
    assertThat(requests()).hasSize(1);
    assertThat(warnings(output))
        .contains(
            "push refusé status="
                + status
                + " host="
                + PushServiceSimulator.FCM
                + " subscription="
                + (41_000 + status))
        .doesNotContain(Sentinels.ENDPOINT_PATH);
  }

  @ParameterizedTest(name = "Retry-After « {0} » → {1} s")
  @CsvSource(
      delimiter = '|',
      nullValues = {"ABSENT", "VIDE"},
      value = {
        "120|120",
        "0|0",
        "86400|86400",
        "86401|86400",
        "99999999999999999999|86400",
        "-1|VIDE",
        "1.5|VIDE",
        "abc|VIDE",
        "''|VIDE",
        "ABSENT|VIDE",
        "Wed, 21 Oct 2015 07:28:00 GMT|0",
        "Fri, 01 Jan 2100 00:00:00 GMT|86400"
      })
  @DisplayName("SC-NOTIF-014 Retry-After d'une 429 : secondes ou date, borné à 24 h, sinon vide")
  void retryAfterHeader(String header, Long seconds) {
    var response = aResponse().withStatus(429);
    if (header != null) {
      response.withHeader("Retry-After", header);
    }
    PushServiceSimulator.SERVER.stubFor(post(urlPathEqualTo("/retry-after")).willReturn(response));
    assertThat(send(at(14, PushServiceSimulator.FCM, "/retry-after")))
        .isEqualTo(
            new PushResult.Refused(429, Optional.ofNullable(seconds).map(Duration::ofSeconds)));
  }

  @Test
  @DisplayName("SC-NOTIF-014 redirection avec Retry-After : en-tête ignoré")
  void redirectRetryAfterIgnored() {
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathEqualTo("/moved-later"))
            .willReturn(aResponse().withStatus(302).withHeader("Retry-After", "120")));
    assertThat(send(at(15, PushServiceSimulator.FCM, "/moved-later")))
        .isEqualTo(new PushResult.Refused(302));
  }

  @ParameterizedTest
  @ValueSource(ints = {301, 302, 307, 308})
  @DisplayName("SC-NOTIF-014 redirection : refusée et jamais suivie")
  void redirect(int status) {
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathEqualTo("/moved"))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader(
                        "Location", "https://" + PushServiceSimulator.APPLE + "/redirected")));
    stub("/redirected", 201);
    assertThat(send(at(5, PushServiceSimulator.FCM, "/moved")))
        .isEqualTo(new PushResult.Refused(status));
    assertThat(requests()).extracting(LoggedRequest::getUrl).containsExactly("/moved");
    assertThat(PushServiceSimulator.RESOLVED).doesNotContain(PushServiceSimulator.APPLE);
  }

  private PushResult timed(PushTarget target, Duration min, Duration max) {
    long start = System.nanoTime();
    PushResult result = send(target);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(min, max);
    return result;
  }

  @Test
  @DisplayName("SC-NOTIF-014 réponse après 9 s : panne au délai total de 8 s")
  void timeout(CapturedOutput output) {
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathEqualTo("/slow"))
            .willReturn(aResponse().withStatus(201).withFixedDelay(9_000)));
    assertThat(
            timed(
                at(6, PushServiceSimulator.FCM, "/slow"),
                Duration.ofMillis(7_500),
                Duration.ofMillis(8_900)))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.TIMEOUT));
    assertThat(warnings(output))
        .contains(
            "push en échec kind=TIMEOUT host=" + PushServiceSimulator.FCM + " subscription=6");
  }

  @Test
  @DisplayName("SC-NOTIF-014 connexion fermée sans réponse : panne, un seul appel")
  void closedConnection() {
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathEqualTo("/reset")).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
    assertThat(send(at(7, PushServiceSimulator.FCM, "/reset")))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.IO));
    assertThat(requests()).hasSize(1);
  }

  @Test
  @DisplayName("SC-NOTIF-014 connexion refusée : panne, journalisée, jamais propagée")
  void connectionRefused(CapturedOutput output) {
    assertThat(send(at(8, PushServiceSimulator.REFUSED, "/x")))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.CONNECT));
    assertThat(warnings(output))
        .contains(
            "push en échec kind=CONNECT host=" + PushServiceSimulator.REFUSED + " subscription=8");
  }

  @Test
  @DisplayName("SC-NOTIF-014 établissement de connexion sans fin : panne bornée")
  void silentServer() {
    PushResult result =
        timed(
            at(9, PushServiceSimulator.SILENT, "/x"), Duration.ofSeconds(3), Duration.ofSeconds(9));
    assertThat(result)
        .isInstanceOfSatisfying(
            PushResult.Failure.class,
            f ->
                assertThat(f.kind())
                    .isIn(
                        PushResult.FailureKind.CONNECT,
                        PushResult.FailureKind.TIMEOUT,
                        PushResult.FailureKind.TLS));
  }

  @Test
  @DisplayName("SC-NOTIF-014 certificat d'un autre hôte : panne TLS, aucune requête")
  void badCertificate() {
    assertThat(send(at(10, PushServiceSimulator.BAD_CERTIFICATE, "/x")))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.TLS));
    assertThat(requests()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-014 hôte qui résout vers une adresse privée : bloqué, aucune requête")
  void blockedAddress() {
    assertThat(send(at(11, PushServiceSimulator.PRIVATE, "/x")))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.BLOCKED_ADDRESS));
    assertThat(requests()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "https://evil.test/sentinelle",
        "http://fcm.googleapis.com/sentinelle",
        "https://fcm.googleapis.com:443/sentinelle",
        "https://fcm.googleapis.com.evil.test/sentinelle",
        "https://user@fcm.googleapis.com/sentinelle",
        "https://127.0.0.1/sentinelle",
        "https://169.254.169.254/sentinelle"
      })
  @DisplayName("SC-NOTIF-014 endpoint stocké hors liste blanche : jamais appelé ni même résolu")
  void notAllowed(String endpoint, CapturedOutput output) {
    assertThat(send(target(12_012, endpoint)))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.NOT_ALLOWED));
    assertThat(PushServiceSimulator.RESOLVED).isEmpty();
    assertThat(requests()).isEmpty();
    assertThat(warnings(output)).contains("subscription=12012").doesNotContain("/sentinelle");
  }

  @Test
  @DisplayName("SC-NOTIF-014 abonnement aux clés indécodables : résultat, jamais d'exception")
  void invalidSubscription() {
    PushTarget broken =
        new PushTarget(13, "https://fcm.googleapis.com/x", "A".repeat(20), BROWSER.auth());
    assertThat(send(broken))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.INVALID_SUBSCRIPTION));
    assertThat(requests()).isEmpty();
  }

  private static final Duration DEADLINE_MIN = Duration.ofMillis(7_500);
  private static final Duration DEADLINE_MAX = Duration.ofMillis(8_900);
  private static final PushResult TIMED_OUT =
      new PushResult.Failure(PushResult.FailureKind.TIMEOUT);

  private static List<String> warningsOf(CapturedOutput output, long subscription) {
    return warnings(output)
        .lines()
        .filter(l -> l.endsWith("subscription=" + subscription))
        .toList();
  }

  private static void assertSingleWarning(
      CapturedOutput output, String kind, String host, long subscription) {
    assertThat(warningsOf(output, subscription))
        .singleElement()
        .asString()
        .endsWith("push en échec kind=" + kind + " host=" + host + " subscription=" + subscription);
  }

  private static void awaitSlowResolutions(int count) {
    await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> PushServiceSimulator.SLOW_RESOLUTIONS_DONE.get() == count);
  }

  private static void assertNoRequestDuring(Duration duration) {
    await().during(duration).atMost(duration.plusSeconds(2)).until(() -> requests().isEmpty());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-014 résolution DNS de 12 s : panne au délai total de 8 s, rien envoyé ensuite")
  void slowDnsWithinDeadline(CapturedOutput output) {
    assertThat(timed(at(31, PushServiceSimulator.SLOW_DNS, "/x"), DEADLINE_MIN, DEADLINE_MAX))
        .isEqualTo(TIMED_OUT);
    awaitSlowResolutions(1);
    assertNoRequestDuring(Duration.ofSeconds(1));
    assertThat(PushServiceSimulator.RESOLVED).containsExactly(PushServiceSimulator.SLOW_DNS);
    assertSingleWarning(output, "TIMEOUT", PushServiceSimulator.SLOW_DNS, 31);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-014 trois adresses muettes puis une qui répond : panne au délai total de 8 s,"
          + " rien envoyé ensuite")
  void silentAddressesWithinDeadline(CapturedOutput output) {
    assertThat(
            timed(at(32, PushServiceSimulator.SILENT_ADDRESSES, "/x"), DEADLINE_MIN, DEADLINE_MAX))
        .isEqualTo(TIMED_OUT);
    // La quatrième adresse serait atteinte vers 12 s : observer au-delà.
    assertNoRequestDuring(Duration.ofSeconds(5));
    assertThat(PushServiceSimulator.RESOLVED)
        .containsExactly(PushServiceSimulator.SILENT_ADDRESSES);
    assertSingleWarning(output, "TIMEOUT", PushServiceSimulator.SILENT_ADDRESSES, 32);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-014 huit envois bloqués : le neuvième rend au délai total de 8 s, sans permis ni"
          + " résolution")
  void concurrencyLimitWithinDeadline(CapturedOutput output)
      throws InterruptedException, ExecutionException {
    // Quatre par hôte : les huit résolutions sont en cours et survivent à l'échéance.
    List<String> hosts =
        LongStream.range(40, 48)
            .mapToObj(
                id -> id < 44 ? PushServiceSimulator.SLOW_DNS : PushServiceSimulator.SLOW_DNS_BIS)
            .toList();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var blocked =
          LongStream.range(40, 48)
              .mapToObj(id ->
                  pool.submit(() ->
                      timed(at(id, hosts.get((int) id - 40), "/x"), DEADLINE_MIN, DEADLINE_MAX)))
              .toList();
      await().atMost(Duration.ofSeconds(3)).until(() -> PushServiceSimulator.RESOLVED.size() == 8);
      assertThat(timed(at(48, PushServiceSimulator.FCM, "/ninth"), DEADLINE_MIN, DEADLINE_MAX))
          .isEqualTo(TIMED_OUT);
      for (var send : blocked) {
        assertThat(send.get()).isEqualTo(TIMED_OUT);
      }
    }
    awaitSlowResolutions(8);
    assertNoRequestDuring(Duration.ofSeconds(1));
    assertThat(PushServiceSimulator.RESOLVED).containsExactlyInAnyOrderElementsOf(hosts);
    for (int id = 40; id < 48; id++) {
      assertSingleWarning(output, "TIMEOUT", hosts.get(id - 40), id);
    }
    assertSingleWarning(output, "TIMEOUT", PushServiceSimulator.FCM, 48);
  }

  private static byte[] payloadOf(int length) {
    byte[] payload = new byte[length];
    Arrays.fill(payload, (byte) 'a');
    return payload;
  }

  @Test
  @DisplayName("SC-NOTIF-014 charge de 4 079 octets : PAYLOAD_TOO_LARGE, ni résolution ni requête")
  void payloadTooLarge(CapturedOutput output) {
    assertThat(
            gateway.send(
                at(33, PushServiceSimulator.FCM, "/large"),
                payloadOf(4_079),
                Duration.ofSeconds(86_400),
                Urgency.NORMAL))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.PAYLOAD_TOO_LARGE));
    assertThat(PushServiceSimulator.RESOLVED).isEmpty();
    assertThat(requests()).isEmpty();
    assertSingleWarning(output, "PAYLOAD_TOO_LARGE", PushServiceSimulator.FCM, 33);
  }

  @Test
  @DisplayName("SC-NOTIF-014 charge de 4 078 octets : envoyée, corps de 4 181 octets")
  void payloadAtLimit() {
    stub("/limit", 201);
    assertThat(
            gateway.send(
                at(34, PushServiceSimulator.FCM, "/limit"),
                payloadOf(4_078),
                Duration.ofSeconds(86_400),
                Urgency.NORMAL))
        .isEqualTo(new PushResult.Delivered());
    assertThat(requests()).hasSize(1);
    byte[] body = requests().getFirst().getBody();
    assertThat(body).hasSize(4_181);
    assertThat(BROWSER.decrypt(body).payload()).isEqualTo(payloadOf(4_078));
  }
}
