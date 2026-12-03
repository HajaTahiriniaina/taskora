package com.taskora.board.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.taskora.board.config.CommandLineMode.Mode;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * m2 (rattaché à N3 / U14-T3) — un seul prédicat pour le « mode commande » : {@link
 * CommandLineMode} est la seule source de vérité de {@code BoardServiceApplication}, de {@code
 * CommandFlywayStrategyConfig.CommandMode} et des commandes. Seules les options de la ligne de
 * commande comptent, jamais les variables d'environnement ni les propriétés système.
 */
class CommandLineModeTest {

  private static Arguments row(Mode expected, String... args) {
    return Arguments.of(args, expected);
  }

  static Stream<Arguments> table() {
    return Stream.of(
        // SERVE
        row(Mode.SERVE),
        row(Mode.SERVE, "--server.port=0"),
        row(Mode.SERVE, "board.verify=check"),
        row(Mode.SERVE, "board.verify", "board.outbox-drain"),
        row(Mode.SERVE, "--server.port=0", "--board.routing.marker=false"),
        // COMMAND
        row(Mode.COMMAND, "--board.verify=check"),
        row(Mode.COMMAND, "--board.verify"),
        row(Mode.COMMAND, "--board.outbox-drain"),
        row(Mode.COMMAND, "--board.verify=baseline", "--board.verify.baseline-file=/x"),
        row(Mode.COMMAND, "--server.port=0", "--board.outbox-drain"),
        // REFUSED
        row(Mode.REFUSED, "--board.verify.baseline-file=/x"),
        row(Mode.REFUSED, "--board.verifyy=check"),
        row(Mode.REFUSED, "--board.outbox-drainn"),
        row(Mode.REFUSED, "--BOARD.VERIFY=check"),
        row(Mode.REFUSED, "--board.verify=check", "--board.verifyy=x"),
        row(Mode.REFUSED, "--board.outbox-drain", "--board.outbox-drain.x=1"));
  }

  private static ConfigurableEnvironment withCommandLine(String... args) {
    ConfigurableEnvironment env = new StandardEnvironment();
    env.getPropertySources().addFirst(new SimpleCommandLinePropertySource(args));
    return env;
  }

  private static ConditionContext contextOf(ConfigurableEnvironment env) {
    ConditionContext context = mock(ConditionContext.class);
    when(context.getEnvironment()).thenReturn(env);
    return context;
  }

  @ParameterizedTest(name = "{0} → {1}")
  @MethodSource("table")
  @DisplayName("m2 — CommandLineMode.of(String...) : SERVE / COMMAND / REFUSED selon la table")
  void ofArguments(String[] args, Mode expected) {
    assertThat(CommandLineMode.of(args)).isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0} → {1}")
  @MethodSource("table")
  @DisplayName("m2 — CommandLineMode.of(Environment) rend le même résultat que of(String...)")
  void ofEnvironment(String[] args, Mode expected) {
    assertThat(CommandLineMode.of(withCommandLine(args))).isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0} → {1}")
  @MethodSource("table")
  @DisplayName("m2 — CommandMode.matches vaut vrai si et seulement si le mode est COMMAND")
  void conditionMatchesOnlyCommand(String[] args, Mode expected) {
    boolean matches =
        new CommandFlywayStrategyConfig.CommandMode()
            .matches(contextOf(withCommandLine(args)), null);
    assertThat(matches).isEqualTo(expected == Mode.COMMAND);
  }

  @Test
  @DisplayName("m2 — sans source de ligne de commande, of(Environment) rend SERVE")
  void noCommandLineSourceIsServe() {
    assertThat(CommandLineMode.of(new StandardEnvironment())).isEqualTo(Mode.SERVE);
  }

  @Test
  @DisplayName(
      "m2 — une propriété board.verify hors ligne de commande ne déclenche pas la commande")
  void propertyOutsideCommandLineIsServe() {
    ConfigurableEnvironment env = new StandardEnvironment();
    env.getPropertySources()
        .addFirst(
            new MapPropertySource(
                "other", Map.of("board.verify", "check", "BOARD_VERIFY", "check")));
    assertThat(CommandLineMode.of(env)).isEqualTo(Mode.SERVE);
    assertThat(new CommandFlywayStrategyConfig.CommandMode().matches(contextOf(env), null))
        .isFalse();
  }

  @Test
  @DisplayName(
      "m2 — board.outbox-drain en variable d'environnement simulée : SERVE, condition fausse")
  void systemEnvironmentSourceIsServe() {
    ConfigurableEnvironment env = new StandardEnvironment();
    env.getPropertySources()
        .replace(
            StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
            new MapPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of("BOARD_VERIFY", "check", "board.outbox-drain", "true")));
    assertThat(CommandLineMode.of(env)).isEqualTo(Mode.SERVE);
    assertThat(new CommandFlywayStrategyConfig.CommandMode().matches(contextOf(env), null))
        .isFalse();
  }

  @Test
  @DisplayName("m2 — ligne de commande sans option apparentée + board.verify ailleurs : SERVE")
  void otherSourceIgnoredEvenWithCommandLine() {
    ConfigurableEnvironment env = withCommandLine("--server.port=0");
    env.getPropertySources()
        .addLast(new MapPropertySource("other", Map.of("board.verify", "check")));
    assertThat(CommandLineMode.of(env)).isEqualTo(Mode.SERVE);
  }
}
