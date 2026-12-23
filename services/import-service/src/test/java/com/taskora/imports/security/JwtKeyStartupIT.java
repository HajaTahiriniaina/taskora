package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.CommandJvm;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.Sentinels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-037 — sans clé publique lisible, le service refuse de démarrer (I-ADR-9 point 2). */
class JwtKeyStartupIT {
  private static final String MESSAGE = "JWT_PUBLIC_KEY_PATH est illisible ou invalide.";

  @TempDir Path tmp;

  private static Map<String, String> env(Path key) {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("IMPORT_DB_URL", ImportDatabase.jdbcUrl("taskora"));
    env.put("JWT_PUBLIC_KEY_PATH", key.toString());
    return env;
  }

  private static void assertRefused(CommandJvm.Result result, String message) {
    assertThat(result.servedHttp()).as("aucun serveur ne doit démarrer").isFalse();
    assertThat(result.exitCode()).as(result.output()).isNotZero();
    assertThat(result.output()).contains(message);
    Sentinels.secrets().forEach(s -> assertThat(result.output()).doesNotContain(s));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"absent", "vide", "charabia", "dossier"})
  @DisplayName(
      "SC-IMPORT-037 — clé publique absente ou invalide : refus de démarrer, message exact")
  void badKey(String kind) throws IOException {
    Path key = tmp.resolve("public.pem");
    switch (kind) {
      case "vide" -> Files.createFile(key);
      case "charabia" ->
          Files.writeString(key, "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----\n");
      case "dossier" -> Files.createDirectory(key);
      default -> {
        // fichier absent
      }
    }
    assertRefused(CommandJvm.run(env(key)), MESSAGE);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-037 — le contrôle de la clé ne masque ni la configuration (I-ADR-6) ni les droits du compte")
  void otherRefusalsFirst() {
    Map<String, String> noPassword = env(tmp.resolve("absent.pem"));
    noPassword.remove("IMPORT_DB_PASSWORD");
    CommandJvm.Result first = CommandJvm.run(noPassword);
    assertRefused(first, "IMPORT_DB_PASSWORD est obligatoire.");
    assertThat(first.output()).doesNotContain(MESSAGE);
    Map<String, String> noRights = env(tmp.resolve("absent.pem"));
    noRights.put("IMPORT_DB_USER", ImportDatabase.NO_RIGHTS_USER);
    noRights.put("IMPORT_DB_PASSWORD", ImportDatabase.NO_RIGHTS_PASSWORD);
    CommandJvm.Result second = CommandJvm.run(noRights);
    assertRefused(second, "Le compte import n'a pas les droits attendus.");
    assertThat(second.output()).doesNotContain(MESSAGE);
  }
}
