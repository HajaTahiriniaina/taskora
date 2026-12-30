package com.taskora.gateway.errors;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-009 — identity injoignable (connexion refusée) sur une route publique servie, sans jeton :
 * 502 de la gateway au corps exact, jamais la forme Lexik.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PublicRouteIdentityUnreachableTest {
  private static final byte[] BODY =
      "{\"error\":\"Erreur interne du serveur.\"}".getBytes(StandardCharsets.UTF_8);

  private static final GatewayFixture FIX =
      GatewayFixture.create(Map.of("IDENTITY_UPSTREAM", "127.0.0.1:" + closedPort()));

  private static int closedPort() {
    try (ServerSocket s = new ServerSocket(0)) {
      return s.getLocalPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({"POST, /api/auth/login", "GET, /api/auth/x"})
  @DisplayName("SC-GW-009 — identity injoignable sur une route publique : 502 au corps exact")
  void publicRouteWithUnreachableIdentityGives502(String method, String path) {
    RawHttp.Response r =
        "POST".equals(method)
            ? RawHttp.send(
                port,
                method,
                path,
                "{}".getBytes(StandardCharsets.UTF_8),
                "Content-Type: application/json")
            : RawHttp.send(port, method, path);

    assertThat(r.status()).isEqualTo(502);
    assertThat(r.body()).isEqualTo(BODY);
    assertThat(r.header("Content-Type")).startsWith("application/json");
    assertThat(r.hasHeader("WWW-Authenticate")).isFalse();
  }
}
