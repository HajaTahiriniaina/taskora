package com.taskora.gateway.routing;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-RETRAIT-008 — toutes les méthodes de {@code /api/attachments/{id}/content} vont à
 * ATTACHMENT_T1 ; le 405 du service (même corps que Symfony) est relayé à l'identique.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AttachmentContentMethodsTest {
  private static final GatewayFixture FIX = GatewayFixture.create(java.util.Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  private List<LoggedRequest> seenByAttachment() {
    return FIX.server("ATTACHMENT_T1_UPSTREAM")
        .findAll(com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor(anyUrl()));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS"})
  @DisplayName("SC-RETRAIT-008 — méthode refusée sur /content : 405 d'attachment relayé tel quel")
  void refusedMethodIsAnsweredByAttachment(String method) {
    String body =
        "{\"error\":\"No route found for \\\""
            + method
            + " http://taskora.test/api/attachments/1/content\\\": Method Not Allowed (Allow: GET)\"}";
    FIX.server("ATTACHMENT_T1_UPSTREAM")
        .stubFor(
            any(anyUrl())
                .atPriority(1)
                .willReturn(
                    aResponse()
                        .withStatus(405)
                        .withHeader("Content-Type", "application/json")
                        .withHeader("Cache-Control", "no-cache, private")
                        .withHeader("Content-Length", String.valueOf(body.length()))
                        .withBody(body)));
    byte[] sent = "contenu".getBytes(StandardCharsets.UTF_8);

    RawHttp.Response r =
        RawHttp.send(
            port, method, "/api/attachments/1/content", sent, FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isEqualTo(405);
    assertThat(r.bodyText()).isEqualTo(body);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(seenByAttachment())
        .singleElement()
        .satisfies(seen -> {
          assertThat(seen.getMethod().getName()).isEqualTo(method);
          assertThat(seen.getUrl()).isEqualTo("/api/attachments/1/content");
          assertThat(seen.getBody()).isEqualTo(sent);
        });
    assertThat(FIX.totalHits()).isEqualTo(1);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"})
  @DisplayName(
      "SC-RETRAIT-008 — toutes les méthodes de /content atteignent ATTACHMENT_T1, lui seul")
  void everyMethodReachesAttachmentT1(String method) {
    RawHttp.Response r =
        RawHttp.send(
            port, method, "/api/attachments/abc/content", FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isEqualTo(200);
    assertThat(seenByAttachment()).hasSize(1);
    assertThat(FIX.totalHits()).isEqualTo(1);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"POST", "DELETE"})
  @DisplayName("SC-RETRAIT-008 — sans jeton : 401 de la gateway, attachment n'est pas appelé")
  void withoutTokenAttachmentIsNotCalled(String method) {
    assertThat(RawHttp.send(port, method, "/api/attachments/1/content").status()).isEqualTo(401);
    assertThat(FIX.totalHits()).isZero();
  }
}
