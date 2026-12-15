package com.taskora.notification.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.notification.support.EcKeys;
import com.taskora.notification.support.Sentinels;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-NOTIF-016 — refus de démarrer, messages exacts de N-ADR-7, sans valeur. */
class ConfigurationGuardTest {
  private static final String PAIR_TOGETHER =
      "VAPID_PUBLIC_KEY et VAPID_PRIVATE_KEY doivent être fournies ensemble.";
  private static final String INTERNAL =
      "INTERNAL_SECRET_BOARD_TO_NOTIFICATION est vide, trop court ou réutilisé.";
  private static final String SUBJECT = "VAPID_SUBJECT doit commencer par mailto: ou https://.";

  private static Map<String, String> env(String... overrides) {
    Map<String, String> env = Sentinels.baseEnv();
    for (int i = 0; i < overrides.length; i += 2) {
      if (overrides[i + 1] == null) {
        env.remove(overrides[i]);
      } else {
        env.put(overrides[i], overrides[i + 1]);
      }
    }
    return env;
  }

  private static NotificationProperties validate(Map<String, String> env) {
    return ConfigurationGuard.validate(env::get);
  }

  private static void refused(Map<String, String> env, String message) {
    assertThatThrownBy(() -> validate(env))
        .isInstanceOf(ConfigurationException.class)
        .hasMessage(message);
  }

  @Test
  @DisplayName("SC-NOTIF-016 configuration valide : valeurs lues et défauts de N-ADR-7")
  void valid() {
    NotificationProperties p =
        validate(env("NOTIFICATION_DB_URL", null, "NOTIFICATION_DB_USER", null));
    assertThat(p.dbUrl()).isEqualTo("jdbc:mariadb://database:3306/taskora");
    assertThat(p.dbUser()).isEqualTo("notification");
    assertThat(p.dbPassword()).isEqualTo(Sentinels.DB_PASSWORD);
    assertThat(p.legacyZone()).isEqualTo(ZoneId.of("Europe/Paris"));
    assertThat(p.vapidPublicKey()).isEqualTo(Sentinels.VAPID.publicKey());
    assertThat(p.vapidPrivateKey()).isEqualTo(Sentinels.VAPID.privateKey());
    assertThat(p.vapidSubject()).isEqualTo(Sentinels.SUBJECT);
    assertThat(p.internalSecret()).isEqualTo(Sentinels.INTERNAL_SECRET);
    assertThat(p.jwtPublicKeyPath()).isEqualTo(Path.of("/run/taskora/jwt/public.pem"));
    assertThat(p.routingMarker()).isFalse();
    assertThat(p.pushConfigured()).isTrue();
  }

  @Test
  @DisplayName("SC-NOTIF-016 toString() sans aucune valeur")
  void toStringWithoutValues() {
    String text = validate(env()).toString();
    assertThat(text).isNotBlank().doesNotContain(Sentinels.VAPID.publicKey());
    for (String secret : Sentinels.secrets()) {
      assertThat(text).doesNotContain(secret);
    }
    assertThat(text).doesNotContain(Sentinels.SUBJECT);
  }

  @ParameterizedTest
  @ValueSource(strings = {"on", "off", "ON", "true", ""})
  @DisplayName("SC-NOTIF-008 le marqueur n'est activé que par la valeur « on »")
  void marker(String value) {
    assertThat(validate(env("NOTIFICATION_ROUTING_MARKER", value)).routingMarker())
        .isEqualTo("on".equals(value));
  }

  @ParameterizedTest
  @CsvSource({"''", "' '"})
  @DisplayName("SC-NOTIF-016 mot de passe de base absent ou vide")
  void dbPassword(String value) {
    refused(
        env("NOTIFICATION_DB_PASSWORD", value.isBlank() ? null : value),
        "NOTIFICATION_DB_PASSWORD est obligatoire.");
    refused(env("NOTIFICATION_DB_PASSWORD", ""), "NOTIFICATION_DB_PASSWORD est obligatoire.");
  }

  static Stream<Arguments> internalSecrets() {
    String longPassword = "p".repeat(40);
    return Stream.of(
        Arguments.of("absent", env("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", null)),
        Arguments.of("vide", env("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", "")),
        Arguments.of("31 caractères", env("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", "s".repeat(31))),
        Arguments.of(
            "égal au mot de passe",
            env(
                "NOTIFICATION_DB_PASSWORD",
                longPassword,
                "INTERNAL_SECRET_BOARD_TO_NOTIFICATION",
                longPassword)),
        Arguments.of(
            "égal à la clé VAPID privée",
            env("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", Sentinels.VAPID.privateKey())));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("internalSecrets")
  @DisplayName("SC-NOTIF-016 secret interne vide, trop court ou réutilisé")
  void internalSecret(String label, Map<String, String> env) {
    refused(env, INTERNAL);
  }

  @Test
  @DisplayName("SC-NOTIF-016 secret interne de 32 caractères accepté")
  void internalSecretMinimum() {
    assertThat(
            validate(env("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", "s".repeat(32))).internalSecret())
        .hasSize(32);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "INTERNAL_API_SECRET",
        "INTERNAL_SECRET_BOARD_TO_SYMFONY",
        "INTERNAL_SECRET_IDENTITY_TO_BOARD",
        "INTERNAL_SECRET_BOARD_TO_ATTACHMENT",
        "JWT_PASSPHRASE",
        "JWT_SECRET_KEY",
        "AWS_SECRET_ACCESS_KEY"
      })
  @DisplayName("SC-NOTIF-016 secret d'un autre service : refus ; variable vide : ignorée")
  void forbidden(String name) {
    refused(env(name, "valeur-factice"), name + " ne doit pas être fourni à notification-service.");
    assertThat(validate(env(name, ""))).isNotNull();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-016 parité : deux clés VAPID vides → démarrage, non configuré, sujet par défaut")
  void bothKeysEmpty() {
    for (String value : new String[] {"", null}) {
      NotificationProperties p =
          validate(
              env("VAPID_PUBLIC_KEY", value, "VAPID_PRIVATE_KEY", value, "VAPID_SUBJECT", value));
      assertThat(p.pushConfigured()).isFalse();
      assertThat(p.vapidPublicKey()).isNull();
      assertThat(p.vapidPrivateKey()).isNull();
      assertThat(p.vapidSubject()).isEqualTo("mailto:admin@example.com");
    }
  }

  @Test
  @DisplayName("SC-NOTIF-016 une seule clé VAPID : refus")
  void oneKeyOnly() {
    refused(env("VAPID_PUBLIC_KEY", ""), PAIR_TOGETHER);
    refused(env("VAPID_PRIVATE_KEY", null), PAIR_TOGETHER);
  }

  static Stream<Arguments> keys() {
    byte[] pub = EcKeys.unb64(Sentinels.VAPID.publicKey());
    byte[] priv = EcKeys.unb64(Sentinels.VAPID.privateKey());
    byte[] offCurve = pub.clone();
    offCurve[64] ^= 1;
    byte[] prefix = pub.clone();
    prefix[0] = 3;
    String badPublic = "VAPID_PUBLIC_KEY est invalide.";
    String badPrivate = "VAPID_PRIVATE_KEY est invalide.";
    return Stream.of(
        Arguments.of("VAPID_PUBLIC_KEY", EcKeys.b64(Arrays.copyOf(pub, 64)), badPublic),
        Arguments.of("VAPID_PUBLIC_KEY", EcKeys.b64(Arrays.copyOf(pub, 66)), badPublic),
        Arguments.of("VAPID_PUBLIC_KEY", EcKeys.b64(prefix), badPublic),
        Arguments.of("VAPID_PUBLIC_KEY", EcKeys.b64(offCurve), badPublic),
        Arguments.of("VAPID_PUBLIC_KEY", Base64.getUrlEncoder().encodeToString(pub), badPublic),
        Arguments.of("VAPID_PUBLIC_KEY", Base64.getEncoder().encodeToString(pub), badPublic),
        Arguments.of("VAPID_PUBLIC_KEY", Sentinels.VAPID.publicKey() + "\n", badPublic),
        Arguments.of("VAPID_PRIVATE_KEY", EcKeys.b64(Arrays.copyOf(priv, 31)), badPrivate),
        Arguments.of("VAPID_PRIVATE_KEY", EcKeys.b64(new byte[32]), badPrivate),
        Arguments.of("VAPID_PRIVATE_KEY", "+/=" + "A".repeat(40), badPrivate),
        Arguments.of(
            "VAPID_PRIVATE_KEY",
            EcKeys.VapidStrings.generate().privateKey(),
            "VAPID_PUBLIC_KEY ne correspond pas à VAPID_PRIVATE_KEY."));
  }

  @ParameterizedTest(name = "{0} : {2}")
  @MethodSource("keys")
  @DisplayName("SC-NOTIF-016 clé VAPID invalide ou paire incohérente")
  void invalidKeys(String variable, String value, String message) {
    refused(env(variable, value), message);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://exemple.test/contact",
        "mailto:",
        "admin@exemple.test",
        "https://",
        "https:/contact",
        "MAILTO:a@exemple.test",
        "mailto:é@exemple.test",
        "mailto:a@exemple.test\n",
        " mailto:a@exemple.test"
      })
  @DisplayName("SC-NOTIF-016 VAPID_SUBJECT ni mailto: ni https:")
  void badSubject(String subject) {
    refused(env("VAPID_SUBJECT", subject), SUBJECT);
  }

  @ParameterizedTest
  @ValueSource(strings = {"mailto:admin@example.com", "https://exemple.test/contact"})
  @DisplayName("SC-NOTIF-016 VAPID_SUBJECT mailto: ou https:// accepté")
  void goodSubject(String subject) {
    assertThat(validate(env("VAPID_SUBJECT", subject)).vapidSubject()).isEqualTo(subject);
  }
}
