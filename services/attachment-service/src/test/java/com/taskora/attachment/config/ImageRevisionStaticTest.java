package com.taskora.attachment.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * A-ATT-27 point 4 : l'image d'attachment-service porte sa révision. La valeur réelle de
 * l'étiquette est contrôlée sur l'image construite par le job {@code attachment-image}.
 */
class ImageRevisionStaticTest {
  private static final String FALLBACK = "${SOURCE_REVISION:-unknown}";

  /** Instructions de l'étape finale, lignes de continuation réunies, commentaires retirés. */
  private static List<String> finalStage() throws IOException {
    String text =
        Files.readString(Path.of("Dockerfile"))
            .replaceAll("(?m)^\\s*#.*\\R", "")
            .replaceAll("\\\\\\R", " ");
    List<String> lines = text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    int from = 0;
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).startsWith("FROM ")) {
        from = i;
      }
    }
    return lines.subList(from, lines.size());
  }

  private static int indexOf(List<String> lines, String regex) {
    Pattern pattern = Pattern.compile(regex);
    for (int i = 0; i < lines.size(); i++) {
      if (pattern.matcher(lines.get(i)).find()) {
        return i;
      }
    }
    return -1;
  }

  @Test
  @DisplayName(
      "A-ATT-27 Dockerfile : étiquette org.opencontainers.image.revision depuis ARG SOURCE_REVISION,"
          + " unknown par défaut, en fin d'étape finale")
  void dockerfileLabelsTheRevision() throws IOException {
    List<String> stage = finalStage();

    int argument = indexOf(stage, "^ARG\\s+SOURCE_REVISION(=.*)?$");
    int label =
        indexOf(
            stage,
            "^LABEL\\s.*org\\.opencontainers\\.image\\.revision=\"?"
                + Pattern.quote(FALLBACK)
                + "\"?(\\s|$)");

    assertThat(argument).as("ARG SOURCE_REVISION dans l'étape finale").isNotNegative();
    assertThat(label).as("LABEL revision=%s après l'ARG", FALLBACK).isGreaterThan(argument);
    assertThat(stage.subList(argument, stage.size()))
        .as("rien de coûteux après l'ARG : la reconstruction reste en cache")
        .noneMatch(l -> l.startsWith("RUN ") || l.startsWith("COPY ") || l.startsWith("ADD "));
  }

  @Test
  @DisplayName(
      "A-ATT-27 docker-compose.yml : SOURCE_REVISION transmis au service attachment, unknown par"
          + " défaut")
  void composePassesTheRevision() throws IOException {
    Map<String, Object> compose =
        new Yaml().load(Files.readString(Path.of("../../docker-compose.yml")));
    Map<?, ?> services = (Map<?, ?>) compose.get("services");
    Map<?, ?> attachment = (Map<?, ?>) services.get("attachment");
    Map<?, ?> build = (Map<?, ?>) attachment.get("build");

    Map<?, ?> args = (Map<?, ?>) build.get("args");

    assertThat(String.valueOf(args.get("SOURCE_REVISION"))).isEqualTo(FALLBACK);
  }
}
