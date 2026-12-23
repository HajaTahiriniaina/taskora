package com.taskora.gateway.loginlimit;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RecordingUpstream;
import java.io.IOException;
import java.net.Socket;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-025 — clé « off » : ni 429, ni lecture du corps. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
class LoginLimitSwitchedOffTest {
  private static final RecordingUpstream STREAMED = new RecordingUpstream();
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @AfterAll
  static void close() {
    STREAMED.close();
  }

  @LocalServerPort int port;

  @Test
  @DisplayName(
      "SC-GW-025 — clé off : le corps n'est pas lu, identity reçoit la requête avant sa fin ; aucun 429")
  void offMeansNoReadAndNoLimit() throws IOException {
    writeSwitch(FIX, "off");
    identityAnswers(FIX, 401);
    for (int i = 0; i < 15; i++) {
      RawHttp.Response r = login(port, credentials("jane@example.test"));
      assertThat(r.status()).isEqualTo(401);
    }

    FIX.writeRaw(
        FIX.upstreamsContent(Map.of("IDENTITY_UPSTREAM", STREAMED.hostPort()))
            + "map \"\" $gateway_login_limit { default \"off\"; }\n");
    await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> {
          login(port, credentials("jane@example.test"));
          return !STREAMED.exchanges().isEmpty();
        });
    STREAMED.reset();

    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.getOutputStream().write(RawHttp.head("POST", "/api/auth/login", port, 1000));
      socket.getOutputStream().write("{\"email\":".getBytes());
      socket.getOutputStream().flush();

      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(STREAMED.exchanges()).hasSize(1));
      assertThat(STREAMED.exchanges().getFirst().complete()).isFalse();
    }
  }
}
