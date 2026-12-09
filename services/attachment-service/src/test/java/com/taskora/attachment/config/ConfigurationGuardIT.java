package com.taskora.attachment.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.support.AttachmentContextTestBase;
import com.taskora.attachment.support.ChildJvm;
import com.taskora.attachment.support.Sentinels;
import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-027 (critique) — refus de démarrer, intégration de contexte : le service réel ({@code
 * main}) est lancé dans un processus séparé avec une configuration invalide ; il s'arrête avant
 * toute connexion (URL de base injoignable), avec le message exact d'A-ATT-7 et sans aucune valeur
 * dans sa sortie. Acceptation : contexte complet démarré avec un pilote vide, des identifiants AWS
 * vides et sans {@code GOTENBERG_URL}.
 */
class ConfigurationGuardIT extends AttachmentContextTestBase {
  private static final List<String> SYS =
      List.of("-Dserver.port=0", "-Dmanagement.server.port=0", "-Dlogging.level.root=INFO");

  @TempDir static Path local;

  @DynamicPropertySource
  static void acceptedConfiguration(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> overrides = new LinkedHashMap<>();
    overrides.put("STORAGE_DRIVER", () -> "");
    overrides.put("AWS_ACCESS_KEY_ID", () -> "");
    overrides.put("AWS_SECRET_ACCESS_KEY", () -> "");
    registerProperties(r, overrides);
  }

  @Autowired AttachmentProperties properties;
  @Autowired ObjectStoragePort storage;

  static Stream<Arguments> refusals() {
    return Stream.of(
        Arguments.of(
            "s3 sans bucket",
            (Consumer<Map<String, String>>)
                env -> {
                  env.put("STORAGE_DRIVER", "s3");
                  env.put("AWS_S3_REGION", "eu-west-3");
                },
            "STORAGE_DRIVER=s3 requiert AWS_S3_BUCKET et AWS_S3_REGION."),
        Arguments.of(
            "s3 sans région",
            (Consumer<Map<String, String>>)
                env -> {
                  env.put("STORAGE_DRIVER", "s3");
                  env.put("AWS_S3_BUCKET", Sentinels.BUCKET);
                },
            "STORAGE_DRIVER=s3 requiert AWS_S3_BUCKET et AWS_S3_REGION."),
        Arguments.of(
            "point d'accès relatif",
            (Consumer<Map<String, String>>)
                env -> {
                  env.put("STORAGE_DRIVER", "s3");
                  env.put("AWS_S3_BUCKET", Sentinels.BUCKET);
                  env.put("AWS_S3_REGION", "eu-west-3");
                  env.put("AWS_S3_ENDPOINT", Sentinels.TOKEN + ":9090");
                },
            "AWS_S3_ENDPOINT doit être une URL absolue."),
        Arguments.of(
            "mot de passe de base vide",
            (Consumer<Map<String, String>>) env -> env.put("ATTACHMENT_DB_PASSWORD", ""),
            "ATTACHMENT_DB_PASSWORD est obligatoire."),
        Arguments.of(
            "secret interne réutilisé",
            (Consumer<Map<String, String>>)
                env -> env.put("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", Sentinels.DB_PASSWORD),
            "INTERNAL_SECRET_BOARD_TO_ATTACHMENT est vide, trop court ou réutilisé."),
        Arguments.of(
            "secret interdit",
            (Consumer<Map<String, String>>)
                env -> env.put("INTERNAL_SECRET_BOARD_TO_SYMFONY", Sentinels.TOKEN),
            "INTERNAL_SECRET_BOARD_TO_SYMFONY ne doit pas être fourni à attachment-service."),
        Arguments.of(
            "espace temporaire insuffisant",
            (Consumer<Map<String, String>>)
                env -> env.put("ATTACHMENT_UPLOAD_CONCURRENCY", "100000"),
            "Espace temporaire insuffisant pour les téléversements."));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refusals")
  @DisplayName(
      "SC-ATTACH-027 — configuration invalide : le service refuse de démarrer (code ≠ 0), message"
          + " exact d'A-ATT-7, aucune valeur dans la sortie, aucune connexion à la base")
  void refusesToStart(String label, Consumer<Map<String, String>> change, String message) {
    Map<String, String> env = Sentinels.baseEnv(local.toString());
    env.put("AWS_ACCESS_KEY_ID", Sentinels.AWS_KEY_ID);
    env.put("AWS_SECRET_ACCESS_KEY", Sentinels.AWS_SECRET);
    change.accept(env);
    ChildJvm.Result r = ChildJvm.run(env, SYS, 120);
    assertThat(r.timedOut()).as("arrêt rapide").isFalse();
    assertThat(r.exitCode()).as(r.output()).isNotZero();
    assertThat(r.output()).contains(message);
    for (String secret : Sentinels.secrets()) {
      assertThat(r.output()).as("sortie sans valeur").doesNotContain(secret);
    }
    assertThat(r.output()).doesNotContain(Sentinels.BUCKET).doesNotContain("127.0.0.1:9");
    assertThat(r.output()).doesNotContain("Tomcat started").doesNotContain("HikariPool-1 - Start");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-027 — pilote vide → local, identifiants AWS vides acceptés, GOTENBERG_URL absente"
          + " → http://converter:3000 : le contexte démarre")
  void acceptedDefaults() {
    assertThat(properties.storageDriver()).isEqualTo(AttachmentProperties.StorageDriver.LOCAL);
    assertThat(properties.s3AccessKeyId()).isNullOrEmpty();
    assertThat(properties.gotenbergUrl()).isEqualTo(URI.create("http://converter:3000"));
    assertThat(storage.describe()).startsWith("local:");
  }
}
