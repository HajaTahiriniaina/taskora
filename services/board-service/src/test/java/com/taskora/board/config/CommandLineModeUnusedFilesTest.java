package com.taskora.board.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.config.CommandLineMode.Mode;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-TRASH-024 — {@code --board.unused-files} est une commande ; une faute de frappe, un refus. */
class CommandLineModeUnusedFilesTest {

  private static Arguments row(Mode expected, String... args) {
    return Arguments.of(args, expected);
  }

  static Stream<Arguments> table() {
    return Stream.of(
        row(Mode.COMMAND, "--board.unused-files=count"),
        row(Mode.COMMAND, "--board.unused-files=delete", "--board.unused-files.confirm=3"),
        row(Mode.REFUSED, "--board.unused-files.confirm=3"),
        row(Mode.REFUSED, "--board.unused-files.confirme=3", "--board.unused-files=delete"),
        row(Mode.REFUSED, "--board.unused-filess=count"),
        row(Mode.REFUSED, "--Board.Unused-Files=count"));
  }

  @ParameterizedTest(name = "{0} → {1}")
  @MethodSource("table")
  @DisplayName("SC-TRASH-024 — mode déduit de la ligne de commande")
  void mode(String[] args, Mode expected) {
    assertThat(CommandLineMode.of(args)).isEqualTo(expected);
  }
}
