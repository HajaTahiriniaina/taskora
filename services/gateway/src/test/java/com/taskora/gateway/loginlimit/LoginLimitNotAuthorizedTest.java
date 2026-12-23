package com.taskora.gateway.loginlimit;

import static com.taskora.gateway.support.LoginProbe.credentials;
import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** G-ADR-14 point 1 — sans l'autorisation de la configuration, la clé « on » ne suffit pas. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoginLimitNotAuthorizedTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    writeSwitch(FIX, "on");
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @Test
  @DisplayName("SC-GW-025 — clé on sans autorisation de configuration : aucun 429")
  void fileKeyAloneDoesNotLimit() {
    identityAnswers(FIX, 401);

    for (int i = 0; i < 15; i++) {
      assertThat(login(port, credentials("jane@example.test")).status()).isEqualTo(401);
    }
  }
}
