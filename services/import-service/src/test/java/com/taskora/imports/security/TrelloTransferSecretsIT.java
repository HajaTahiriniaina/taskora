package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.FakeAttachment.Reply;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.Sentinels;
import com.taskora.imports.support.TransferTestBase;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** SC-IMPORT-008 (critique) — la clé et le jeton ne sont écrits nulle part. */
@ExtendWith(OutputCaptureExtension.class)
class TrelloTransferSecretsIT extends TransferTestBase {
  private static final String NAME = "Nom-Sentinelle-" + Sentinels.hex(6) + ".bin";

  enum Outcome {
    SUCCESS(200),
    TOKEN_REFUSED(422),
    RATE_LIMITED(200),
    ATTACHMENT_DOWN(200),
    EXCEPTION(500);

    private final int status;

    Outcome(int status) {
      this.status = status;
    }
  }

  private void assertAbsent(String where, String text) {
    assertThat(text).as(where).doesNotContain(KEY).doesNotContain(TOKEN);
  }

  @ParameterizedTest
  @EnumSource(Outcome.class)
  @DisplayName(
      "SC-IMPORT-008 après succès, 401, 429, panne et exception : ni base, journaux, réponses, corps internes")
  void credentialsNowhere(Outcome outcome, CapturedOutput output) {
    file(BOARD_ID, CARD, 1, NAME);
    Set<String> threads = ConcurrentHashMap.newKeySet();
    ATTACHMENT.onCall(
        c -> Thread.getAllStackTraces().keySet().forEach(t -> threads.add(t.getName())));
    trello(ok("contenu"));
    switch (outcome) {
      case TOKEN_REFUSED -> trello(1, status(401));
      case RATE_LIMITED -> trello(1, status(429));
      case ATTACHMENT_DOWN -> ATTACHMENT.script(Reply.of(503));
      case EXCEPTION ->
          ImportDatabase.rootExecute(
              List.of(
                  "CREATE TRIGGER taskora.test_t2_panne BEFORE UPDATE ON"
                      + " taskora.trello_import_file FOR EACH ROW SIGNAL SQLSTATE '45000' SET"
                      + " MESSAGE_TEXT = 'panne de test'"));
      default -> {
        // succès
      }
    }
    HttpResponse<String> r;
    try {
      r = transfer(BOARD_ID);
    } finally {
      ImportDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.test_t2_panne"));
    }

    assertThat(r.statusCode()).as(r.body()).isEqualTo(outcome.status);
    assertAbsent("réponse", r.body() + r.headers().map());
    String logs = output.getAll();
    assertAbsent("journaux", logs);
    assertThat(logs).as("ni nom ni URL dans les journaux").doesNotContain(NAME, fileUrl(1));
    for (String table :
        List.of(
            "taskora.trello_import_file",
            "taskora.attachment",
            "taskora.card",
            "`import`.file_claim")) {
      assertAbsent(table, ImportDatabase.query("SELECT * FROM " + table).toString());
    }
    ATTACHMENT
        .calls()
        .forEach(
            c -> assertAbsent("appel interne", c.path() + c.headers() + c.fields() + c.head()));
    threads.forEach(t -> assertAbsent("nom de fil", t));
    if (outcome == Outcome.SUCCESS || outcome == Outcome.ATTACHMENT_DOWN) {
      assertThat(ATTACHMENT.calls()).hasSize(1);
    }
  }
}
