package com.taskora.imports.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.CommandJvm;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.FakeBoard.Reply;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.Sentinels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-IMPORT-016 et 044 — {@code --import.trello} quand la réponse de board est perdue. */
class ImportCommandLostReplyIT extends ImportWebTestBase {
  @TempDir Path tmp;

  static List<Reply> lost() {
    return List.of(Reply.cut(), Reply.truncated(), Reply.error(502), Reply.error(504));
  }

  @ParameterizedTest
  @MethodSource("lost")
  @DisplayName(
      "SC-IMPORT-016 / SC-IMPORT-044 — réponse de board perdue deux fois : code 1, « le tableau a peut-être été créé », à vérifier avant toute relance")
  void lostReply(Reply reply) throws IOException {
    Path file =
        Files.write(tmp.resolve("export.json"), Exports.bytes(Exports.export("Réponse perdue")));
    Map<String, String> env = Sentinels.baseEnv();
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    env.put("IMPORT_DB_URL", ImportDatabase.jdbcUrl("taskora"));
    env.put("BOARD_INTERNAL_URL", BOARD.url());
    BOARD.script(reply, reply);

    CommandJvm.Result r = CommandJvm.run(env, "--import.trello=" + file, "--import.owner=" + ALICE);

    assertThat(BOARD.requests()).hasSize(2);
    assertThat(r.servedHttp()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(r.output())
        .containsPattern("(?iu)tableau a (peut-être été|été peut-être) créé")
        .containsPattern("(?iu)vérifi")
        .containsPattern("(?iu)relanc")
        .doesNotContain("importé.");
    Sentinels.secrets().forEach(s -> assertThat(r.output()).doesNotContain(s));
  }
}
