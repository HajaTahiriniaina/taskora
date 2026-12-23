package com.taskora.gateway.loginlimit;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-026 — compteur par IP activé : l'IP comptée est X-Real-IP, posée par nginx. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"gateway.login-limit.enabled=true", "gateway.login-limit.max-failures-per-ip=10"})
class LoginLimitByIpTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    writeSwitch(FIX, "on");
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    identityAnswers(FIX, 401);
  }

  private int attempt(int i, byte[] body, String realIp) {
    return login(
            port, body, "X-Real-IP: " + realIp, "X-Forwarded-For: 198.51.100." + i + ", " + realIp)
        .status();
  }

  @Test
  @DisplayName("SC-GW-026 — un X-Forwarded-For choisi par le client ne contourne pas la limite")
  void forwardedForIsNeverRead() {
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(i, credentials("a" + i + "@example.test"), "203.0.113.10")).isEqualTo(401);
    }

    assertThat(attempt(11, credentials("z@example.test"), "203.0.113.10")).isEqualTo(429);
    assertThat(attempt(12, credentials("z@example.test"), "203.0.113.11")).isEqualTo(401);
  }

  @Test
  @DisplayName("SC-GW-026 — corps illisible : compté par IP")
  void unreadableBodiesAreCountedByIp() {
    byte[] body = "pas du JSON".getBytes(StandardCharsets.UTF_8);
    for (int i = 0; i < 10; i++) {
      assertThat(attempt(i, body, "203.0.113.20")).isEqualTo(401);
    }

    assertThat(attempt(11, body, "203.0.113.20")).isEqualTo(429);
    // Le compteur commun est plein lui aussi : seul un e-mail ASCII montre que l'IP a compté.
    byte[] ascii = credentials("y@example.test");
    assertThat(attempt(12, ascii, "203.0.113.20")).isEqualTo(429);
    assertThat(attempt(13, ascii, "203.0.113.21")).isEqualTo(401);
  }
}
