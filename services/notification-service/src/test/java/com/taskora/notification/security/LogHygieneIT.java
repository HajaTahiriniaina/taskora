package com.taskora.notification.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import com.taskora.notification.support.Browser;
import com.taskora.notification.support.NotificationContextTestBase;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.VapidJwt;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-NOTIF-017 (critique) — journaux et secrets : valeurs sentinelles (clé VAPID privée, secret
 * interne, mot de passe, endpoint, {@code p256dh}, {@code auth}, JWT, texte) et 0 occurrence dans
 * les journaux ; actuator seulement sur le port de gestion.
 */
@Import(PushServiceSimulator.Beans.class)
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneIT extends NotificationContextTestBase {
  @LocalServerPort int port;
  @LocalManagementPort int managementPort;
  @Autowired PushGatewayPort gateway;

  @DynamicPropertySource
  static void verbose(DynamicPropertyRegistry r) {
    registerProperties(
        r,
        Map.of(
            "logging.level.root", () -> "INFO",
            "logging.level.com.taskora", () -> "DEBUG"));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-017 succès, expiré, refus, pannes, hors liste, clés invalides : aucune valeur"
          + " sentinelle, ni endpoint, ni JWT dans les journaux")
  void noSecretInLogs(CapturedOutput output) {
    PushServiceSimulator.SERVER.resetAll();
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathMatching("/201/.*")).willReturn(aResponse().withStatus(201)));
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathMatching("/410/.*")).willReturn(aResponse().withStatus(410)));
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathMatching("/500/.*"))
            .willReturn(aResponse().withStatus(500).withBody("erreur " + Sentinels.MESSAGE)));
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathMatching("/reset/.*")).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
    Browser browser = Browser.create();
    byte[] payload = ("{\"body\":\"" + Sentinels.MESSAGE + "\"}").getBytes(StandardCharsets.UTF_8);
    String suffix = "/" + Sentinels.ENDPOINT_PATH;
    List<String> endpoints =
        List.of(
            "https://" + PushServiceSimulator.FCM + "/201" + suffix,
            "https://" + PushServiceSimulator.FCM + "/410" + suffix,
            "https://" + PushServiceSimulator.FCM + "/500" + suffix,
            "https://" + PushServiceSimulator.FCM + "/reset" + suffix,
            "https://" + PushServiceSimulator.REFUSED + suffix,
            "https://" + PushServiceSimulator.PRIVATE + suffix,
            "https://" + PushServiceSimulator.BAD_CERTIFICATE + suffix,
            "https://evil.test" + suffix);
    long id = 1;
    for (String endpoint : endpoints) {
      gateway.send(
          new PushTarget(id++, endpoint, browser.p256dh(), browser.auth()),
          payload,
          Duration.ofSeconds(60),
          Urgency.NORMAL);
    }
    gateway.send(
        new PushTarget(id, endpoints.getFirst(), "A".repeat(87), browser.auth()),
        payload,
        Duration.ofSeconds(60),
        Urgency.NORMAL);

    List<LoggedRequest> requests = PushServiceSimulator.SERVER.findAll(anyRequestedFor(anyUrl()));
    assertThat(requests).hasSizeGreaterThanOrEqualTo(4);
    String all = output.getAll();
    for (String secret : Sentinels.secrets()) {
      assertThat(all).doesNotContain(secret);
    }
    assertThat(all)
        .doesNotContain(browser.p256dh())
        .doesNotContain(browser.auth())
        .doesNotContain("vapid t=");
    for (LoggedRequest r : requests) {
      VapidJwt jwt = VapidJwt.parse(r.getHeader("Authorization"));
      assertThat(all).doesNotContain(jwt.headerSegment()).doesNotContain(jwt.claimsSegment());
    }
    for (String endpoint : endpoints) {
      assertThat(all).doesNotContain(endpoint);
    }
  }

  @Test
  @DisplayName("SC-NOTIF-017 démarrage : configuration jamais journalisée")
  void startupLogsClean(CapturedOutput output) {
    for (String secret : Sentinels.secrets()) {
      assertThat(output.getAll()).doesNotContain(secret);
    }
  }

  @Test
  @DisplayName("SC-NOTIF-017 journaux de fil de HttpClient jamais activés (JWT dans les en-têtes)")
  void wireLogsOff() {
    for (String name :
        List.of("org.apache.hc.client5.http.wire", "org.apache.hc.client5.http.headers")) {
      assertThat(LoggerFactory.getLogger(name).isInfoEnabled()).as(name).isFalse();
    }
  }

  @Test
  @DisplayName("SC-NOTIF-017 actuator absent du port de l'API, health seul sur le port de gestion")
  void actuatorOnlyOnManagementPort() throws Exception {
    assertThat(managementPort).isNotEqualTo(port);
    HttpClient http = HttpClient.newHttpClient();
    HttpResponse<String> api = get(http, port, "/actuator/health");
    assertThat(api.statusCode()).isNotEqualTo(200);
    assertThat(api.body()).doesNotContain("\"UP\"");
    HttpResponse<String> management = get(http, managementPort, "/actuator/health");
    assertThat(management.statusCode()).isEqualTo(200);
    assertThat(management.body()).contains("\"UP\"");
    assertThat(get(http, managementPort, "/actuator/env").statusCode()).isEqualTo(404);

    YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
    yaml.setResources(new ClassPathResource("application.yml"));
    Properties p = yaml.getObject();
    assertThat(p).isNotNull();
    assertThat(p.getProperty("management.server.port")).isEqualTo("8091");
    assertThat(p.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
  }

  private static HttpResponse<String> get(HttpClient http, int port, String path) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
        HttpResponse.BodyHandlers.ofString());
  }
}
