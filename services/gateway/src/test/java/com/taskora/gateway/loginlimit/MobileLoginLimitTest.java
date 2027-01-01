package com.taskora.gateway.loginlimit;

import static com.taskora.gateway.support.LoginProbe.identityAnswers;
import static com.taskora.gateway.support.LoginProbe.login;
import static com.taskora.gateway.support.LoginProbe.reachedIdentity;
import static com.taskora.gateway.support.LoginProbe.writeSwitch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-MOB-021 — la limite de tentatives vaut pour une connexion mobile, quel que soit son corps. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
class MobileLoginLimitTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of(), "30s");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  /** Coupée puis rallumée : tous les compteurs, le compteur commun compris, repartent de zéro. */
  @BeforeEach
  void reset() {
    FIX.resetAll();
    identityAnswers(FIX, 401);
    writeSwitch(FIX, "off");
    awaitLimit(false);
    writeSwitch(FIX, "on");
    awaitLimit(true);
    FIX.resetAll();
    identityAnswers(FIX, 401);
  }

  private void awaitLimit(boolean active) {
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          String email = freshEmail();
          int last = 0;
          for (int i = 0; i < 11; i++) {
            last = attempt("{\"email\":\"" + email + "\",\"password\":\"x\"}");
          }
          assertThat(last).isEqualTo(active ? 429 : 401);
        });
  }

  private static String freshEmail() {
    return "u" + UUID.randomUUID() + "@example.test";
  }

  private int attempt(String body) {
    return login(port, body.getBytes(StandardCharsets.UTF_8)).status();
  }

  @Test
  @DisplayName("SC-MOB-021 — ordre des champs, champs répétés, web ou mobile : un seul compteur")
  void everyShapeSharesTheCounter() {
    String email = "\"email\":\"" + freshEmail() + "\"";
    String password = "\"password\":\"mot-de-passe-de-test\"";
    List<String> shapes =
        List.of(
            "{" + email + "," + password + ",\"refresh\":true}",
            "{\"refresh\":true," + password + "," + email + "}",
            "{\"refresh\":false," + email + "," + password + ",\"refresh\":true}",
            "{\"email\":\"autre@example.test\"," + password + ",\"refresh\":true," + email + "}",
            "{" + email + "," + password + "}");

    for (int i = 0; i < 10; i++) {
      assertThat(attempt(shapes.get(i % shapes.size()))).as("tentative " + (i + 1)).isEqualTo(401);
    }

    assertThat(shapes).allSatisfy(shape -> assertThat(attempt(shape)).isEqualTo(429));
    assertThat(reachedIdentity(FIX)).isEqualTo(10);
  }

  @Test
  @DisplayName("SC-MOB-021 — corps mobile de plus de 64 Kio : compteur commun, adresses variées")
  void oversizeBodyUsesTheCommonCounter() {
    String padding = ",\"refresh\":true,\"pad\":\"" + "x".repeat(65_536) + "\"}";

    for (int i = 0; i < 10; i++) {
      assertThat(attempt("{\"email\":\"" + freshEmail() + "\",\"password\":\"x\"" + padding))
          .isEqualTo(401);
    }

    assertThat(attempt("{\"email\":\"" + freshEmail() + "\",\"password\":\"x\"" + padding))
        .isEqualTo(429);
  }
}
