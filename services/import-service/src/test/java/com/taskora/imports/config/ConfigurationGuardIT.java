package com.taskora.imports.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ChildJvm;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.Sentinels;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-034 (critique) — refus de démarrer du processus réel (environnement vide complété par
 * les seules variables données) : code de sortie non nul, message explicite, journal sans valeur
 * secrète ; compte MariaDB sans les droits attendus.
 */
class ConfigurationGuardIT {
  static Stream<Arguments> refusals() {
    return Stream.of(
        Arguments.of("IMPORT_DB_PASSWORD", "", "IMPORT_DB_PASSWORD est obligatoire."),
        Arguments.of(
            "INTERNAL_SECRET_IMPORT_TO_BOARD",
            "trop-court",
            "INTERNAL_SECRET_IMPORT_TO_BOARD est vide, trop court ou réutilisé."),
        Arguments.of(
            "INTERNAL_SECRET_IMPORT_TO_ATTACHMENT",
            "",
            "INTERNAL_SECRET_IMPORT_TO_ATTACHMENT est vide, trop court ou réutilisé."),
        Arguments.of("BOARD_INTERNAL_URL", "ftp://web:8088", "BOARD_INTERNAL_URL est invalide."),
        Arguments.of(
            "ATTACHMENT_INTERNAL_URL", "http://u:p@web", "ATTACHMENT_INTERNAL_URL est invalide."),
        Arguments.of(
            "JWT_PASSPHRASE",
            "phrase-factice",
            "JWT_PASSPHRASE ne doit pas être fourni à import-service."),
        Arguments.of(
            "TRELLO_TOKEN",
            "jeton-factice",
            "TRELLO_TOKEN ne doit pas être fourni à import-service."));
  }

  @ParameterizedTest(name = "{0} → {2}")
  @MethodSource("refusals")
  @DisplayName(
      "SC-IMPORT-034 le processus refuse de démarrer avec un message explicite sans valeur")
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
    assertThat(result.output()).doesNotContain("phrase-factice").doesNotContain("jeton-factice");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-034 compte MariaDB sans droit sur trello_import_file : refus, message sans valeur")
  void accountWithoutRights() {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("IMPORT_DB_URL", ImportDatabase.jdbcUrl("taskora"));
    env.put("IMPORT_DB_USER", ImportDatabase.NO_RIGHTS_USER);
    env.put("IMPORT_DB_PASSWORD", ImportDatabase.NO_RIGHTS_PASSWORD);
    ChildJvm.Result result = ChildJvm.run(env, 90);
    assertThat(result.timedOut()).as(result.output()).isFalse();
    assertThat(result.exitCode()).isNotZero();
    assertThat(result.output()).contains("Le compte import n'a pas les droits attendus.");
    assertThat(result.output()).doesNotContain(ImportDatabase.NO_RIGHTS_PASSWORD);
  }

  @Test
  @DisplayName("SC-IMPORT-034 base injoignable : refus, journal sans le mot de passe")
  void unreachableDatabase() {
    ChildJvm.Result result = ChildJvm.run(Sentinels.baseEnv(), 90);
    assertThat(result.timedOut()).as(result.output()).isFalse();
    assertThat(result.exitCode()).isNotZero();
    assertThat(result.output()).doesNotContain(Sentinels.DB_PASSWORD);
  }
}
