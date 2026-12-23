package com.taskora.imports.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SC-IMPORT-051 : lecture de la ligne de commande, sans processus. */
class CommandLineModeTest {

  @Test
  @DisplayName("SC-IMPORT-051 sans option d'import : démarrage du service")
  void serve() {
    assertThat(CommandLineMode.of()).isEqualTo(new CommandLineMode.Serve());
    assertThat(CommandLineMode.of("--server.port=0", "--important=1", "import.trello=x"))
        .isEqualTo(new CommandLineMode.Serve());
  }

  @Test
  @DisplayName("SC-IMPORT-051 commandes complètes : valeurs reprises telles quelles")
  void complete() {
    assertThat(CommandLineMode.of("--import.owner=a@b.test", "--import.trello=/x y.json"))
        .isEqualTo(new CommandLineMode.Import("/x y.json", "a@b.test"));
    assertThat(CommandLineMode.of("--import.verify=baseline", "--import.verify.baseline-file=e"))
        .isEqualTo(new CommandLineMode.Verify(true, "e"));
    assertThat(CommandLineMode.of("--import.verify.baseline-file=e", "--import.verify=check"))
        .isEqualTo(new CommandLineMode.Verify(false, "e"));
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "--import.trello=f --import.owner=      | import.owner, import.trello",
        "--import.trello= --import.owner=a       | import.owner, import.trello",
        "--import.trello=f --import.trello=g --import.owner=a | import.owner, import.trello",
        "--import.trello=f                       | import.trello",
        "--import-trello=f                       | import-trello",
        "--IMPORT.verify=check                   | IMPORT.verify",
        "--import.verify=check                   | import.verify",
        "--import.verify=tout --import.verify.baseline-file=e"
            + " | import.verify, import.verify.baseline-file",
        "--import.verify=check --import.verify.baseline-file="
            + " | import.verify, import.verify.baseline-file"
      })
  @DisplayName("SC-IMPORT-051 incomplète, répétée ou inconnue : refus qui nomme sans valeur")
  void refused(String line, String options) {
    assertThat(CommandLineMode.of(line.split(" "))).isEqualTo(new CommandLineMode.Refused(options));
  }
}
