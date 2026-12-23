package com.taskora.gateway.logging;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-011 étendu au 429 — refus journalisé, sans e-mail, IP complète ni mot de passe. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
class LoginLimitLogHygieneTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    writeSwitch(FIX, "on");
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @Test
  @DisplayName(
      "SC-GW-011 — 429 : une ligne de refus, sans e-mail, IP complète, mot de passe ni chaîne de requête")
  void refusalIsLoggedWithoutSecrets() {
    identityAnswers(FIX, 401);
    String[] ip = {"X-Real-IP: 203.0.113.77"};
    for (int i = 0; i < 10; i++) {
      login(port, credentials("secret.person@example.test"), ip);
    }

    try (LogCapture logs = new LogCapture()) {
      assertThat(login(port, credentials("secret.person@example.test"), ip).status())
          .isEqualTo(429);

      assertThat(logs.events())
          .anyMatch(e ->
              (e.getLevel() == Level.INFO || e.getLevel() == Level.WARN)
                  && e.getLoggerName().startsWith("com.taskora.gateway")
                  && !e.getLoggerName().endsWith(".access")
                  && e.getFormattedMessage().contains("203.0.113."));
      assertThat(logs.all())
          .doesNotContain("secret.person")
          .doesNotContain("203.0.113.77")
          .doesNotContain("mot-de-passe-de-test");
    }
  }
}
