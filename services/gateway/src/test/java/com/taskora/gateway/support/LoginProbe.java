package com.taskora.gateway.support;

import com.github.tomakehurst.wiremock.client.WireMock;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Outils des tests E9 : clé GATEWAY_LOGIN_LIMIT du fichier, réponse d'identity, tentatives. */
public final class LoginProbe {
  private LoginProbe() {}

  public static void writeSwitch(GatewayFixture fixture, String value) {
    fixture.writeRaw(
        fixture.upstreamsContent(Map.of())
            + "map \"\" $gateway_login_limit { default \""
            + value
            + "\"; }\n");
  }

  public static void identityAnswers(GatewayFixture fixture, int status) {
    fixture
        .server("IDENTITY_UPSTREAM")
        .stubFor(
            WireMock.post(WireMock.urlPathMatching("/api/auth/.*"))
                .atPriority(1)
                .willReturn(
                    WireMock.aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":" + status + "}")));
  }

  public static byte[] credentials(String email) {
    return ("{\"email\":\"" + email + "\",\"password\":\"mot-de-passe-de-test\"}")
        .getBytes(StandardCharsets.UTF_8);
  }

  public static RawHttp.Response login(int port, byte[] body, String... headers) {
    return RawHttp.send(port, "POST", "/api/auth/login", body, headers);
  }

  public static int reachedIdentity(GatewayFixture fixture) {
    return fixture.server("IDENTITY_UPSTREAM").getAllServeEvents().size();
  }
}
