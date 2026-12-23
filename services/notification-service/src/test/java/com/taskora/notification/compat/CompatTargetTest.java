package com.taskora.notification.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Garde-fou des tests compat : sans tag, joué par {@code verify}, ne contacte aucune pile. */
class CompatTargetTest {
  private static final String URL = "compat.symfony.url";
  private static final String PROJECT = "compat.compose.project";
  private static final String CONTROL = "compat.converter.control";

  // Tout appel dont le premier argument nomme une cible et qui en reçoit un second : getProperty
  // comme une méthode utilitaire (url, prop…).
  private static final Pattern FALLBACK =
      Pattern.compile("\\w\\(\\s*\"compat\\.[a-z0-9.]*(url|endpoint|project)\"\\s*,");

  private final Map<String, String> saved = new HashMap<>();

  @BeforeEach
  void clear() {
    for (String p : List.of(URL, PROJECT, CONTROL, CompatTarget.CONSENT)) {
      saved.put(p, System.getProperty(p));
      System.clearProperty(p);
    }
  }

  @AfterEach
  void restore() {
    saved.forEach((p, v) -> {
      if (v == null) {
        System.clearProperty(p);
      } else {
        System.setProperty(p, v);
      }
    });
  }

  private static void consent() {
    System.setProperty(CompatTarget.CONSENT, "true");
  }

  @Test
  @DisplayName("sans propriété : échec nommant la propriété, aucune adresse par défaut")
  void missingProperty() {
    consent();
    assertThatThrownBy(() -> CompatTarget.require(URL))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("-D" + URL);
    System.setProperty(URL, "  ");
    assertThatThrownBy(() -> CompatTarget.require(URL)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("sans accord explicite : une adresse locale, même fournie, est refusée")
  void missingConsent() {
    System.setProperty(URL, "http://localhost:8081");
    for (String consent : new String[] {null, "", "false", "yes"}) {
      if (consent != null) {
        System.setProperty(CompatTarget.CONSENT, consent);
      }
      assertThatThrownBy(() -> CompatTarget.require(URL))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("-D" + CompatTarget.CONSENT + "=true");
    }
  }

  @Test
  @DisplayName("propriété et accord : la valeur fournie est rendue")
  void accepted() {
    consent();
    System.setProperty(URL, "http://127.0.0.1:8081");
    assertThat(CompatTarget.require(URL)).isEqualTo("http://127.0.0.1:8081");
  }

  @Test
  @DisplayName("projet compose « taskora » refusé, même avec l'accord")
  void productionProject() {
    consent();
    System.setProperty(PROJECT, "taskora");
    assertThatThrownBy(() -> CompatTarget.composeProject(PROJECT))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("taskora");
    System.setProperty(PROJECT, "taskora-ci-board");
    assertThat(CompatTarget.composeProject(PROJECT)).isEqualTo("taskora-ci-board");
  }

  @Test
  @DisplayName("commande compose : un projet jetable doit être nommé")
  void composeCommands() {
    consent();
    for (String command :
        new String[] {
          "docker compose exec -T api true",
          "docker compose -p taskora run board",
          "docker compose -ptaskora run board",
          "docker compose --project-name=taskora run board",
          "docker compose --project-name taskora run board",
          "docker compose -p"
        }) {
      System.setProperty(CONTROL, command);
      assertThatThrownBy(() -> CompatTarget.composeCommand(CONTROL))
          .as(command)
          .isInstanceOf(IllegalStateException.class);
    }
    System.setProperty(CONTROL, " docker compose -p taskora-ci-board run board ");
    assertThat(CompatTarget.composeCommand(CONTROL))
        .containsExactly("docker", "compose", "-p", "taskora-ci-board", "run", "board");
  }

  @Test
  @DisplayName("le motif détecte un défaut passé à getProperty ou à une méthode utilitaire")
  void fallbackPattern() {
    for (String source :
        new String[] {
          "System.getProperty(\"compat.web.url\", \"x\")",
          "url(\"compat.board.direct.url\", \"x\")",
          "url(\n    \"compat.db.url\",\n    \"x\")",
          "prop(\"compat.s3.endpoint\", FALLBACK)",
          "map.getOrDefault(\"compat.compose.project\", \"x\")"
        }) {
      assertThat(FALLBACK.matcher(source).find()).as(source).isTrue();
    }
    for (String source :
        new String[] {
          "CompatTarget.require(\"compat.web.url\")",
          "System.getProperty(\"compat.s3.region\", \"eu-west-3\")"
        }) {
      assertThat(FALLBACK.matcher(source).find()).as(source).isFalse();
    }
  }

  @Test
  @DisplayName("aucune classe compat ne redonne de valeur par défaut à une adresse ou un projet")
  void noDefaultTarget() throws IOException {
    try (Stream<Path> files =
        Files.list(Path.of("src/test/java/com/taskora/notification/compat"))) {
      for (Path file : files.toList()) {
        assertThat(FALLBACK.matcher(Files.readString(file)).find()).as(file.toString()).isFalse();
      }
    }
  }
}
