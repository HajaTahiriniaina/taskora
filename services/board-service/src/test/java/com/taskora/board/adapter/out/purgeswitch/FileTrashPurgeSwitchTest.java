package com.taskora.board.adapter.out.purgeswitch;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.out.PurgeSwitchState;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-TRASH-012 — lecture de l'interrupteur de la purge (B-ADR-17 point 6) : exactement une ligne
 * {@code map "" $trash_purge_owner { default "api|board|none"; }}, relue à chaque appel ; tout le
 * reste (fichier absent, répertoire, valeur inconnue, ligne en double, espace final) donne {@code
 * UNREADABLE}, donc une purge inactive.
 */
class FileTrashPurgeSwitchTest {
  @TempDir Path dir;

  private Path write(String content) throws IOException {
    Path f = dir.resolve("upstreams.conf");
    Files.writeString(f, content);
    return f;
  }

  private static String line(String owner) {
    return "map \"\" $trash_purge_owner { default \"" + owner + "\"; }";
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @CsvSource({"api,API", "board,BOARD", "none,NONE"})
  @DisplayName("SC-TRASH-012 — les trois valeurs valides sont lues : api, board, none")
  void validValues(String owner, PurgeSwitchState expected) throws IOException {
    assertThat(new FileTrashPurgeSwitch(write(line(owner) + "\n")).read()).isEqualTo(expected);
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — la ligne de l'interrupteur est reconnue au milieu des autres lignes du fichier d'amonts")
  void otherNginxLinesIgnored() throws IOException {
    String content =
        "map \"\" $board_t1_upstream { default \"board\"; }\n"
            + "map \"\" $board_t2_upstream { default \"api\"; }\n"
            + line("board")
            + "\n"
            + "map \"\" $board_t5_upstream { default \"api\"; }\n";
    assertThat(new FileTrashPurgeSwitch(write(content)).read()).isEqualTo(PurgeSwitchState.BOARD);
  }

  @Test
  @DisplayName("SC-TRASH-012 — sans fin de ligne finale : valeur lue")
  void noTrailingNewline() throws IOException {
    assertThat(new FileTrashPurgeSwitch(write(line("none"))).read())
        .isEqualTo(PurgeSwitchState.NONE);
  }

  @Test
  @DisplayName("SC-TRASH-012 — fichier absent : UNREADABLE")
  void absentFile() {
    assertThat(new FileTrashPurgeSwitch(dir.resolve("absent.conf")).read())
        .isEqualTo(PurgeSwitchState.UNREADABLE);
  }

  @Test
  @DisplayName("SC-TRASH-012 — un répertoire à la place du fichier : UNREADABLE")
  void directory() {
    assertThat(new FileTrashPurgeSwitch(dir).read()).isEqualTo(PurgeSwitchState.UNREADABLE);
  }

  @Test
  @DisplayName("SC-TRASH-012 — fichier vide : UNREADABLE")
  void emptyFile() throws IOException {
    assertThat(new FileTrashPurgeSwitch(write("")).read()).isEqualTo(PurgeSwitchState.UNREADABLE);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(strings = {"API", "Board", "both", "", "api ", "board;", "1", "on"})
  @DisplayName("SC-TRASH-012 — valeur inconnue ou mal casée : UNREADABLE")
  void wrongValue(String owner) throws IOException {
    assertThat(new FileTrashPurgeSwitch(write(line(owner) + "\n")).read())
        .isEqualTo(PurgeSwitchState.UNREADABLE);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(
      strings = {
        "map \"\" $trash_purge_owner { default \"board\"; } ",
        " map \"\" $trash_purge_owner { default \"board\"; }",
        "map \"\"  $trash_purge_owner { default \"board\"; }",
        "map \"\" $trash_purge_owner { default \"board\"; };",
        "# map \"\" $trash_purge_owner { default \"board\"; }",
        "map \"\" $trash_purge_owner { default \"board\"; } # api",
        "map \"\" $other_owner { default \"board\"; }",
        "map \"\" $trash_purge_owner { default 'board'; }"
      })
  @DisplayName(
      "SC-TRASH-012 — ligne non conforme (espace final ou initial, doublé, commentée, autre variable, apostrophes) : UNREADABLE")
  void nonConformingLine(String text) throws IOException {
    assertThat(new FileTrashPurgeSwitch(write(text + "\n")).read())
        .isEqualTo(PurgeSwitchState.UNREADABLE);
  }

  @Test
  @DisplayName("SC-TRASH-012 — deux lignes d'interrupteur (même valeur ou non) : UNREADABLE")
  void duplicateLines() throws IOException {
    assertThat(new FileTrashPurgeSwitch(write(line("board") + "\n" + line("board") + "\n")).read())
        .isEqualTo(PurgeSwitchState.UNREADABLE);
    assertThat(new FileTrashPurgeSwitch(write(line("board") + "\n" + line("api") + "\n")).read())
        .isEqualTo(PurgeSwitchState.UNREADABLE);
  }

  @Test
  @DisplayName("SC-TRASH-012 — aucune ligne d'interrupteur parmi d'autres lignes : UNREADABLE")
  void noSwitchLine() throws IOException {
    assertThat(
            new FileTrashPurgeSwitch(write("map \"\" $board_t1_upstream { default \"board\"; }\n"))
                .read())
        .isEqualTo(PurgeSwitchState.UNREADABLE);
  }

  @Test
  @DisplayName("SC-TRASH-012 — le fichier est relu à chaque appel, sans cache")
  void rereadsEveryTime() throws IOException {
    Path f = write(line("api") + "\n");
    FileTrashPurgeSwitch sw = new FileTrashPurgeSwitch(f);
    assertThat(sw.read()).isEqualTo(PurgeSwitchState.API);
    Files.writeString(f, line("board") + "\n");
    assertThat(sw.read()).isEqualTo(PurgeSwitchState.BOARD);
    Files.writeString(f, line("none") + "\n");
    assertThat(sw.read()).isEqualTo(PurgeSwitchState.NONE);
    Files.delete(f);
    assertThat(sw.read()).isEqualTo(PurgeSwitchState.UNREADABLE);
    Files.writeString(f, line("board") + "\n");
    assertThat(sw.read()).isEqualTo(PurgeSwitchState.BOARD);
  }
}
