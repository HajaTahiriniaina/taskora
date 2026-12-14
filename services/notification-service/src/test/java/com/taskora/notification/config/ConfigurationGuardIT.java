package com.taskora.notification.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ChildJvm;
import com.taskora.notification.support.NotificationContextTestBase;
import com.taskora.notification.support.Sentinels;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-NOTIF-016 (critique) — refus de démarrer du processus réel (environnement vide complété par
 * les seules variables données), et démarrage sans clés VAPID (parité avec Symfony).
 */
@ExtendWith(OutputCaptureExtension.class)
class ConfigurationGuardIT extends NotificationContextTestBase {
  private static final String WARN =
      "Web Push non configuré : VAPID_PUBLIC_KEY et VAPID_PRIVATE_KEY sont vides.";

  @Autowired NotificationProperties properties;

  @DynamicPropertySource
  static void withoutVapid(DynamicPropertyRegistry r) {
    registerProperties(
        r,
        Map.of(
            "VAPID_PUBLIC_KEY", () -> "",
            "VAPID_PRIVATE_KEY", () -> "",
            "VAPID_SUBJECT", () -> ""));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-016 clés VAPID vides : démarrage, non configuré, sujet par défaut, un seul WARN")
  void startsWithoutVapid(CapturedOutput output) {
    assertThat(properties.pushConfigured()).isFalse();
    assertThat(properties.vapidSubject()).isEqualTo("mailto:admin@example.com");
    assertThat(output.getAll().lines().filter(l -> l.contains(WARN)))
        .hasSize(1)
        .allSatisfy(l -> assertThat(l).contains("WARN"));
  }

  static Stream<Arguments> refusals() {
    return Stream.of(
        Arguments.of("NOTIFICATION_DB_PASSWORD", "", "NOTIFICATION_DB_PASSWORD est obligatoire."),
        Arguments.of(
            "INTERNAL_SECRET_BOARD_TO_NOTIFICATION",
            "trop-court",
            "INTERNAL_SECRET_BOARD_TO_NOTIFICATION est vide, trop court ou réutilisé."),
        Arguments.of(
            "VAPID_PUBLIC_KEY",
            "",
            "VAPID_PUBLIC_KEY et VAPID_PRIVATE_KEY doivent être fournies ensemble."),
        Arguments.of("VAPID_PUBLIC_KEY", "AAAA", "VAPID_PUBLIC_KEY est invalide."),
        Arguments.of(
            "VAPID_SUBJECT",
            "http://exemple.test",
            "VAPID_SUBJECT doit commencer par mailto: ou https://."),
        Arguments.of(
            "JWT_PASSPHRASE",
            "phrase-factice",
            "JWT_PASSPHRASE ne doit pas être fourni à notification-service."));
  }

  @ParameterizedTest(name = "{0} → {2}")
  @MethodSource("refusals")
  @DisplayName("SC-NOTIF-016 le processus refuse de démarrer avec un message explicite sans valeur")
  void processRefuses(String variable, String value, String message) {
    Map<String, String> env = Sentinels.baseEnv();
    env.put(variable, value);
    ChildJvm.Result result = ChildJvm.run(env, 60);
    assertThat(result.timedOut()).as(result.output()).isFalse();
    assertThat(result.exitCode()).isNotZero();
    assertThat(result.output()).contains(message);
    for (String secret : Sentinels.secrets()) {
      assertThat(result.output()).doesNotContain(secret);
    }
    assertThat(result.output()).doesNotContain("phrase-factice");
  }
}
