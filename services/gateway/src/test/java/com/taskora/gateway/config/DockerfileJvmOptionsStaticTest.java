package com.taskora.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-GW-022 (G-ADR-15, ordre de reprise R1 « Transport ») — options de la JVM de l'image. Lecture
 * statique du Dockerfile du module (répertoire courant de surefire).
 */
class DockerfileJvmOptionsStaticTest {

  private static List<String> javaToolOptions() throws IOException {
    String dockerfile = Files.readString(Path.of("Dockerfile")).replaceAll("(?m)^\\s*#.*$", "");
    Matcher m = Pattern.compile("JAVA_TOOL_OPTIONS=\"([^\"]*)\"").matcher(dockerfile);
    assertThat(m.find()).as("ENV JAVA_TOOL_OPTIONS dans le Dockerfile").isTrue();
    String value = m.group(1);
    assertThat(m.find()).as("une seule définition de JAVA_TOOL_OPTIONS").isFalse();
    return List.of(value.strip().split("\\s+"));
  }

  @Test
  @DisplayName(
      "SC-GW-022 — JAVA_TOOL_OPTIONS : transport natif coupé, tas à 40 %, tampons directs à 128 Mio, options existantes gardées")
  void jvmOptions() throws IOException {
    assertThat(javaToolOptions())
        .containsExactlyInAnyOrder(
            "-XX:MaxRAMPercentage=40",
            "-XX:MaxDirectMemorySize=128m",
            "-Dio.netty.transport.noNative=true",
            "-XX:+ExitOnOutOfMemoryError",
            "-Djava.io.tmpdir=/tmp");
  }
}
