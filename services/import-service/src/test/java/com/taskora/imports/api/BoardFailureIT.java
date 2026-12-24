package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.FakeBoard.Reply;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Sentinels;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** SC-IMPORT-004, 020, 044 vus de l'utilisateur : board en échec ou réponse perdue. */
@ExtendWith(OutputCaptureExtension.class)
class BoardFailureIT extends ImportWebTestBase {
  private static final String TITLE = "titre-sentinelle-" + Sentinels.hex(8);

  private HttpResponse<String> importOnce() {
    return importFile(Exports.bytes(Exports.export(TITLE)));
  }

  private static void assertInternalError(HttpResponse<String> r, CapturedOutput output) {
    assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
    assertThat(json(r)).isEqualTo(JSON.valueToTree(Map.of("error", "Erreur interne du serveur.")));
    assertThat(output.getAll())
        .contains("ERROR")
        .doesNotContain(TITLE)
        .doesNotContain("erreur simulée de board")
        .doesNotContain(Sentinels.SECRET_TO_BOARD);
  }

  @ParameterizedTest(name = "board répond {0}")
  @ValueSource(ints = {400, 401, 404, 409, 413, 500})
  @DisplayName(
      "SC-IMPORT-004 / SC-IMPORT-020 — refus ou panne de board : 500 sans rapport, un seul appel")
  void boardFails(int status, CapturedOutput output) {
    BOARD.script(Reply.error(status));
    assertInternalError(importOnce(), output);
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(output.getAll()).contains(Integer.toString(status));
  }

  static List<Reply> lost() {
    return List.of(Reply.cut(), Reply.error(502), Reply.error(503), Reply.error(504));
  }

  @ParameterizedTest
  @MethodSource("lost")
  @DisplayName(
      "SC-IMPORT-044 — réponse de board perdue : rejeu unique avec la même clé, 201 à l'utilisateur")
  void replayed(Reply first) {
    BOARD.script(first);
    HttpResponse<String> r = importOnce();
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    assertThat(json(r).get("boardId").asInt()).isEqualTo(77);
    assertThat(BOARD.requests()).hasSize(2);
    assertThat(BOARD.requests().get(1).header("Idempotency-Key"))
        .isNotNull()
        .isEqualTo(BOARD.requests().getFirst().header("Idempotency-Key"));
  }

  @ParameterizedTest
  @MethodSource("lost")
  @DisplayName("SC-IMPORT-020 — board injoignable deux fois : 500, deux appels au plus")
  void lostTwice(Reply reply, CapturedOutput output) {
    BOARD.script(reply, reply);
    assertInternalError(importOnce(), output);
    assertThat(BOARD.requests()).hasSize(2);
  }
}
