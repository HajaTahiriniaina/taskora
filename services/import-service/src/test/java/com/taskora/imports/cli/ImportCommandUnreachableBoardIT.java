package com.taskora.imports.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.CommandJvm;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.FakeBoard;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.Sentinels;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-016 — {@code --import.trello} quand board est injoignable : « peut-être créé »
 * seulement si la requête est partie.
 */
class ImportCommandUnreachableBoardIT extends ImportWebTestBase {
  @TempDir Path tmp;

  static List<String> unreachable() {
    // Port sans écoute (connexion refusée) et nom qui ne se résout pas (RFC 6761).
    try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      return List.of("http://127.0.0.1:" + free.getLocalPort(), "http://board.invalid:8080");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private CommandJvm.Result importWith(String boardUrl) throws IOException {
    Path file =
        Files.write(tmp.resolve("export.json"), Exports.bytes(Exports.export("Injoignable")));
    Map<String, String> env = Sentinels.baseEnv();
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    env.put("IMPORT_DB_URL", ImportDatabase.jdbcUrl("taskora"));
    env.put("BOARD_INTERNAL_URL", boardUrl);
    CommandJvm.Result r = CommandJvm.run(env, "--import.trello=" + file, "--import.owner=" + ALICE);
    assertThat(r.servedHttp()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(r.output()).doesNotContain("importé.");
    Sentinels.secrets().forEach(s -> assertThat(r.output()).doesNotContain(s));
    return r;
  }

  @ParameterizedTest
  @MethodSource("unreachable")
  @DisplayName(
      "SC-IMPORT-016 — board injoignable à la connexion : code 1, « rien n'a été envoyé », jamais « peut-être créé »")
  void nothingSent(String boardUrl) throws IOException {
    CommandJvm.Result r = importWith(boardUrl);

    assertThat(r.output())
        .containsPattern("(?iu)rien n['’]a été envoyé")
        .doesNotContainPattern("(?iu)peut-être");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-016 — requête partie, réponse perdue puis board injoignable au rejeu : « peut-être créé »")
  void sentThenUnreachable() throws IOException {
    try (FakeBoard board = new FakeBoard()) {
      board.script(FakeBoard.Reply.cut());
      // Fermé dès la première requête reçue : le rejeu, une seconde plus tard, est refusé.
      Thread closer =
          Thread.ofPlatform()
              .daemon()
              .start(() -> {
                if (board.awaitRequest(Duration.ofSeconds(90))) {
                  board.close();
                }
              });

      CommandJvm.Result r = importWith(board.url());

      closer.interrupt();
      assertThat(board.requests()).hasSize(1);
      assertThat(r.output())
          .containsPattern("(?iu)tableau a (peut-être été|été peut-être) créé")
          .doesNotContainPattern("(?iu)rien n['’]a été envoyé");
    }
  }
}
