package com.taskora.board.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

/**
 * A18, U12 (B-ADR-5 §6), lot R6 — board-service refuse de démarrer si {@code
 * INTERNAL_SECRET_IDENTITY_TO_BOARD} est absent, vide ou blanc. Le message nomme la variable,
 * jamais une valeur. L'ancien {@code INTERNAL_SECRET_BOARD_TO_SYMFONY} n'existe plus : présent, il
 * est sans effet. Les refus sur les secrets qui le remplacent ({@code
 * INTERNAL_SECRET_BOARD_TO_NOTIFICATION}, {@code INTERNAL_SECRET_BOARD_TO_ATTACHMENT}) sont dans
 * {@link NotificationEndpointConfigIT} et {@link StorageEndpointConfigIT}.
 */
@ExtendWith(OutputCaptureExtension.class)
class InternalSecretRequiredTest {
  private static final String IDENTITY_TO_BOARD = "secret-identite-vers-board-0123456789abcdef";
  private static final String OLD = "secret-board-vers-symfony-fedcba9876543210";
  private static final String VARIABLE = "INTERNAL_SECRET_IDENTITY_TO_BOARD";

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(BoardProperties.class)
  static class PropertiesOnly {}

  /** Valeurs injectées telles quelles (withPropertyValues retirerait les espaces). */
  private static ApplicationContextRunner runner(Map<String, Object> props) {
    return new ApplicationContextRunner()
        .withUserConfiguration(PropertiesOnly.class)
        .withInitializer(context ->
            context
                .getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource("t", props)));
  }

  private static Map<String, Object> properties(String identityToBoard) {
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("board.jwt.public-key-path", "/tmp/absent/public.pem");
    props.put("board.legacy.schema", "taskora");
    props.put("board.legacy.zone", "Europe/Paris");
    props.put("board.outbox.relay.enabled", "false");
    props.put("board.routing.marker", "false");
    props.put("board.purge.enabled", "false");
    if (identityToBoard != null) {
      props.put("board.internal.identity-to-board-secret", identityToBoard);
    }
    return props;
  }

  /** Noms de variables seuls, reliés par le vrai {@code application.yml}. */
  private static ApplicationContextRunner environment(Map<String, Object> variables) {
    return runner(variables).withInitializer(new ConfigDataApplicationContextInitializer());
  }

  private static String causeMessages(Throwable failure) {
    List<String> messages = new ArrayList<>();
    for (Throwable t = failure; t != null; t = t.getCause()) {
      messages.add(String.valueOf(t.getMessage()));
    }
    return String.join("\n", messages);
  }

  private static List<String> components(Class<?> type) {
    return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
  }

  private static void assertRefused(ApplicationContextRunner runner) {
    runner.run(context -> {
      assertThat(context).hasFailed();
      assertThat(causeMessages(context.getStartupFailure())).contains(VARIABLE).doesNotContain(OLD);
    });
  }

  private static void assertStarts(ApplicationContextRunner runner) {
    runner.run(context -> {
      assertThat(context).hasNotFailed();
      BoardProperties p = context.getBean(BoardProperties.class);
      assertThat(p.internal().identityToBoardSecret()).isEqualTo(IDENTITY_TO_BOARD);
      assertThat(p.toString()).doesNotContain(IDENTITY_TO_BOARD).doesNotContain(OLD);
      assertThat(p.internal().toString()).doesNotContain(IDENTITY_TO_BOARD);
    });
  }

  @ParameterizedTest(name = "secret identity → board = \"{0}\"")
  @ValueSource(strings = {"", " ", "\t", " \t \n "})
  @DisplayName(
      "A18/U12 — INTERNAL_SECRET_IDENTITY_TO_BOARD vide ou blanc → démarrage refusé, variable nommée")
  void identityToBoardBlank(String secret, CapturedOutput output) {
    Map<String, Object> props = properties(secret);
    props.put("board.internal.board-to-symfony-secret", OLD);
    assertRefused(runner(props));
    assertThat(output.getAll()).doesNotContain(OLD);
  }

  @Test
  @DisplayName("A18/U12 — secret identity → board absent → démarrage refusé, variable nommée")
  void absent(CapturedOutput output) {
    assertRefused(runner(properties(null)));
    assertRefused(
        environment(new LinkedHashMap<>(Map.of("INTERNAL_SECRET_BOARD_TO_SYMFONY", OLD))));
    assertThat(output.getAll()).doesNotContain(OLD);
  }

  @ParameterizedTest(name = "ancien secret = \"{0}\"")
  @ValueSource(
      strings = {
        "",
        "   ",
        "court",
        "secret-identite-vers-board-0123456789abcdef",
        "secret-board-vers-symfony-fedcba9876543210"
      })
  @DisplayName(
      "R6 — INTERNAL_SECRET_BOARD_TO_SYMFONY encore présent (vide, blanc, court, égal au secret"
          + " identity ou quelconque) : sans effet, board démarre")
  void oldVariableHasNoEffect(String old, CapturedOutput output) {
    Map<String, Object> props = properties(IDENTITY_TO_BOARD);
    props.put("board.internal.board-to-symfony-secret", old);
    props.put("board.symfony.internal-url", "http://api:80");
    assertStarts(runner(props));
    assertStarts(
        environment(
            new LinkedHashMap<>(
                Map.of(
                    VARIABLE,
                    IDENTITY_TO_BOARD,
                    "INTERNAL_SECRET_BOARD_TO_SYMFONY",
                    old,
                    "SYMFONY_INTERNAL_URL",
                    "http://api:80"))));
    assertThat(output.getAll()).doesNotContain(IDENTITY_TO_BOARD).doesNotContain(OLD);
  }

  @Test
  @DisplayName(
      "R6 — BoardProperties ne porte plus rien de Symfony : ni composant symfony ni secret board →"
          + " Symfony")
  void noSymfonyComponent() {
    assertThat(components(BoardProperties.class)).doesNotContain("symfony");
    assertThat(components(BoardProperties.Internal.class)).containsExactly("identityToBoardSecret");
  }
}
