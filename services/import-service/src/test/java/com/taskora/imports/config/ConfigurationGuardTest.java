package com.taskora.imports.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.support.Sentinels;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-034 (critique) — refus de démarrer, messages exacts d'I-ADR-6, sans valeur secrète. */
class ConfigurationGuardTest {
  private static final String BOARD_SECRET = "INTERNAL_SECRET_IMPORT_TO_BOARD";
  private static final String ATTACHMENT_SECRET = "INTERNAL_SECRET_IMPORT_TO_ATTACHMENT";
  private static final String SECRET_MESSAGE = " est vide, trop court ou réutilisé.";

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

  private static ImportProperties validate(Map<String, String> env) {
    return ConfigurationGuard.validate(env::get);
  }

  private static void refused(Map<String, String> env, String message) {
    assertThatThrownBy(() -> validate(env))
        .isInstanceOf(ConfigurationException.class)
        .hasMessage(message);
  }

  @Test
  @DisplayName("SC-IMPORT-034 configuration valide : valeurs lues et défauts d'I-ADR-6")
  void valid() {
    ImportProperties p =
        validate(
            env(
                "IMPORT_DB_URL",
                null,
                "IMPORT_DB_USER",
                null,
                "BOARD_INTERNAL_URL",
                null,
                "ATTACHMENT_INTERNAL_URL",
                null,
                "LEGACY_ZONE",
                null));
    assertThat(p.dbUrl()).isEqualTo("jdbc:mariadb://database:3306/taskora");
    assertThat(p.dbUser()).isEqualTo("import");
    assertThat(p.dbPassword()).isEqualTo(Sentinels.DB_PASSWORD);
    assertThat(p.secretToBoard()).isEqualTo(Sentinels.SECRET_TO_BOARD);
    assertThat(p.secretToAttachment()).isEqualTo(Sentinels.SECRET_TO_ATTACHMENT);
    assertThat(p.boardInternalUrl()).isEqualTo("http://web:8088");
    assertThat(p.attachmentInternalUrl()).isEqualTo("http://web:8088");
    assertThat(p.legacyZone()).isEqualTo(ZoneId.of("Europe/Paris"));
    assertThat(p.jwtPublicKeyPath()).isEqualTo(Path.of("/run/taskora/jwt/public.pem"));
    assertThat(p.routingMarker()).isFalse();
  }

  @Test
  @DisplayName("SC-IMPORT-034 toString() sans aucune valeur")
  void toStringWithoutValues() {
    String text = validate(env()).toString();
    assertThat(text).isNotBlank();
    for (String secret : Sentinels.secrets()) {
      assertThat(text).doesNotContain(secret);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"on", "off", "ON", "true", ""})
  @DisplayName("SC-IMPORT-017 le marqueur de routage n'est activé que par la valeur « on »")
  void marker(String value) {
    assertThat(validate(env("IMPORT_ROUTING_MARKER", value)).routingMarker())
        .isEqualTo("on".equals(value));
  }

  @Test
  @DisplayName("SC-IMPORT-034 mot de passe de base absent ou vide")
  void dbPassword() {
    refused(env("IMPORT_DB_PASSWORD", null), "IMPORT_DB_PASSWORD est obligatoire.");
    refused(env("IMPORT_DB_PASSWORD", ""), "IMPORT_DB_PASSWORD est obligatoire.");
  }

  static Stream<Arguments> invalidSecrets() {
    String reused = "p".repeat(40);
    return Stream.of(
        Arguments.of("secret board absent", env(BOARD_SECRET, null), BOARD_SECRET),
        Arguments.of("secret board vide", env(BOARD_SECRET, ""), BOARD_SECRET),
        Arguments.of(
            "secret board de 31 caractères", env(BOARD_SECRET, "s".repeat(31)), BOARD_SECRET),
        Arguments.of(
            "secret board égal au mot de passe",
            env("IMPORT_DB_PASSWORD", reused, BOARD_SECRET, reused),
            BOARD_SECRET),
        Arguments.of("secret attachment absent", env(ATTACHMENT_SECRET, null), ATTACHMENT_SECRET),
        Arguments.of("secret attachment vide", env(ATTACHMENT_SECRET, ""), ATTACHMENT_SECRET),
        Arguments.of(
            "secret attachment de 31 caractères",
            env(ATTACHMENT_SECRET, "s".repeat(31)),
            ATTACHMENT_SECRET),
        Arguments.of(
            "secret attachment égal au mot de passe",
            env("IMPORT_DB_PASSWORD", reused, ATTACHMENT_SECRET, reused),
            ATTACHMENT_SECRET));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidSecrets")
  @DisplayName(
      "SC-IMPORT-034 secret interne absent, court ou réutilisé : message exact sans valeur")
  void invalidSecret(String label, Map<String, String> env, String name) {
    assertThatThrownBy(() -> validate(env))
        .isInstanceOf(ConfigurationException.class)
        .hasMessage(name + SECRET_MESSAGE);
  }

  @Test
  @DisplayName("SC-IMPORT-034 les deux secrets internes doivent être distincts")
  void secretsMustDiffer() {
    String same = "x".repeat(40);
    assertThatThrownBy(() -> validate(env(BOARD_SECRET, same, ATTACHMENT_SECRET, same)))
        .isInstanceOf(ConfigurationException.class)
        .hasMessageEndingWith(SECRET_MESSAGE)
        .message()
        .doesNotContain(same);
  }

  @ParameterizedTest
  @ValueSource(strings = {"BOARD_INTERNAL_URL", "ATTACHMENT_INTERNAL_URL"})
  @DisplayName("SC-IMPORT-034 URL interne invalide : message exact sans valeur")
  void invalidInternalUrl(String name) {
    for (String bad :
        new String[] {
          "ftp://web:8088",
          "http://u:p@web:8088",
          "http://web:8088?x=1",
          "http://web:8088#f",
          "http:///x",
          "pas une url",
          "web:8088"
        }) {
      assertThatThrownBy(() -> validate(env(name, bad)))
          .as(bad)
          .isInstanceOf(ConfigurationException.class)
          .hasMessage(name + " est invalide.");
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"http://web:8088", "https://board.interne.exemple.test", "http://localhost:9/"})
  @DisplayName("SC-IMPORT-034 URL interne http ou https avec hôte : acceptée")
  void validInternalUrl(String url) {
    ImportProperties p = validate(env("BOARD_INTERNAL_URL", url));
    assertThat(p.boardInternalUrl()).isEqualTo(url);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "INTERNAL_API_SECRET",
        "INTERNAL_SECRET_BOARD_TO_SYMFONY",
        "INTERNAL_SECRET_IDENTITY_TO_BOARD",
        "INTERNAL_SECRET_BOARD_TO_ATTACHMENT",
        "INTERNAL_SECRET_BOARD_TO_NOTIFICATION",
        "JWT_PASSPHRASE",
        "JWT_SECRET_KEY",
        "AWS_SECRET_ACCESS_KEY",
        "VAPID_PRIVATE_KEY",
        "TRELLO_KEY",
        "TRELLO_TOKEN"
      })
  @DisplayName(
      "SC-IMPORT-034 variable interdite fournie : refus, nom seul dans le message, valeur jamais")
  void forbiddenVariable(String name) {
    assertThatThrownBy(() -> validate(env(name, "valeur-factice-interdite")))
        .isInstanceOf(ConfigurationException.class)
        .hasMessage(name + " ne doit pas être fourni à import-service.")
        .message()
        .doesNotContain("valeur-factice-interdite");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-034 variable interdite vide : acceptée (seule une valeur non vide est refusée)")
  void forbiddenVariableEmptyIsIgnored() {
    assertThat(validate(env("JWT_PASSPHRASE", "", "TRELLO_KEY", ""))).isNotNull();
  }

  @Test
  @DisplayName("SC-IMPORT-034 fuseau historique invalide")
  void invalidZone() {
    assertThatThrownBy(() -> validate(env("LEGACY_ZONE", "Mars/Olympus")))
        .isInstanceOf(ConfigurationException.class)
        .message()
        .doesNotContain(Sentinels.DB_PASSWORD);
  }

  @Test
  @DisplayName("SC-IMPORT-034 aucun message de refus ne contient une valeur secrète")
  void noMessageLeaksSecrets() {
    for (Map<String, String> env :
        java.util.List.of(
            env("IMPORT_DB_PASSWORD", null),
            env(BOARD_SECRET, "court"),
            env("BOARD_INTERNAL_URL", "http://u:" + Sentinels.DB_PASSWORD + "@web"))) {
      assertThatThrownBy(() -> validate(env))
          .message()
          .doesNotContain(Sentinels.DB_PASSWORD)
          .doesNotContain(Sentinels.SECRET_TO_BOARD);
    }
  }
}
