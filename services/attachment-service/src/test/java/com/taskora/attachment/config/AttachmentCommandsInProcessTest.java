package com.taskora.attachment.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;

import com.taskora.attachment.support.Sentinels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-ATTACH-026 et 028 — points d'entrée de {@link AttachmentServiceApplication} exécutés dans la
 * JVM de test, sans base ni S3 : commande de contrôle du stockage (pilote local), refus de la
 * commande verify, démarrage du service délégué à Spring Boot.
 */
@ExtendWith(OutputCaptureExtension.class)
class AttachmentCommandsInProcessTest {
  @TempDir Path tmp;

  private String[] args(Map<String, String> overrides, String... extra) {
    Map<String, String> env = Sentinels.baseEnv(tmp.toString());
    env.putAll(overrides);
    List<String> args = new ArrayList<>(List.of(extra));
    env.forEach((name, value) -> args.add("--" + name + "=" + value));
    return args.toArray(String[]::new);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-026 — pilote local : code 0, aucun objet de contrôle restant, base jamais"
          + " contactée, aucun secret dans la sortie")
  void storageCheckLocal(CapturedOutput output) throws IOException {
    int code = AttachmentServiceApplication.storageCheck(args(Map.of()));
    assertThat(code).as(output.getAll()).isZero();
    assertThat(output.getAll()).contains("Le stockage fonctionne.");
    Sentinels.secrets().forEach(secret -> assertThat(output.getAll()).doesNotContain(secret));
    try (Stream<Path> files = Files.walk(tmp)) {
      assertThat(files.filter(Files::isRegularFile)).isEmpty();
    }
  }

  @Test
  @DisplayName("SC-ATTACH-026 — configuration refusée : code 1, aucun secret dans la sortie")
  void storageCheckRefusedConfiguration(CapturedOutput output) {
    int code =
        AttachmentServiceApplication.storageCheck(args(Map.of("ATTACHMENT_DB_PASSWORD", "")));
    assertThat(code).isEqualTo(1);
    assertThat(output.getAll())
        .doesNotContain("Le stockage fonctionne.")
        .doesNotContain(Sentinels.INTERNAL_SECRET);
  }

  @Test
  @DisplayName("SC-ATTACH-028 — verify, mode inconnu : code 1 avant tout contexte")
  void verifyUnknownMode(CapturedOutput output) {
    Path file = tmp.resolve("etat.json");
    int code =
        AttachmentServiceApplication.verify(
            "--attachment.verify=autre", "--attachment.verify.baseline-file=" + file);
    assertThat(code).isEqualTo(1);
    assertThat(output.getAll()).contains("mode ou fichier d'état invalide");
    assertThat(file).doesNotExist();
  }

  @Test
  @DisplayName("SC-ATTACH-028 — verify, configuration refusée : code 1, sans valeur ni état écrit")
  void verifyRefusedConfiguration(CapturedOutput output) {
    Path file = tmp.resolve("etat.json");
    int code =
        AttachmentServiceApplication.verify(
            args(
                Map.of("ATTACHMENT_DB_PASSWORD", ""),
                "--attachment.verify=baseline",
                "--attachment.verify.baseline-file=" + file));
    assertThat(code).isEqualTo(1);
    assertThat(output.getAll())
        .contains("attachment.verify : erreur technique (")
        .doesNotContain(Sentinels.INTERNAL_SECRET);
    assertThat(file).doesNotExist();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — sans option de commande : main démarre le service complet avec les arguments"
          + " reçus")
  void mainStartsService() {
    String[] args = {"--server.port=0"};
    try (MockedStatic<SpringApplication> spring = mockStatic(SpringApplication.class)) {
      AttachmentServiceApplication.main(args);
      spring.verify(() -> SpringApplication.run(AttachmentServiceApplication.class, args));
      spring.verifyNoMoreInteractions();
    }
  }
}
