package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.FakeAttachment.Reply;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.RowProbe;
import com.taskora.imports.support.TransferTestBase;
import com.taskora.imports.support.TrelloSimulator;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-053 (critique) — chaque source du §5 lue par import-service, à la borne et au-delà ;
 * les octets et les lignes lus sont comptés. Une source nouvelle s'ajoute à {@link Source}.
 * (Réponse de board et page d'abandon : lot « laisser sur Trello ».)
 */
@Import(RowProbe.class)
class TrelloTransferBoundsIT extends TransferTestBase {
  private static final int MIB = 1024 * 1024;
  private static final int MAX_FILE = 100 * MIB;
  private static final int MAX_BODY = 64 * 1024;
  private static final String TOO_BIG = "Plus de 100 Mo";
  private static final String NETWORK = "Téléchargement impossible (réseau)";
  private static final String STORAGE = "Copie impossible (stockage)";
  private static final String INVALID_JSON = "{\"error\":\"JSON invalide.\"}";

  /** Sources du §5 servies par cette tranche. */
  enum Source {
    TRANSFER_BODY,
    RETRY_BODY,
    ANNOUNCED_IN_DATABASE,
    TRELLO_STREAM,
    TRELLO_CONTENT_LENGTH,
    TRELLO_ERROR_BODY,
    TRELLO_HEADERS,
    ATTACHMENT_RESPONSE,
    FILES_PER_PASS,
    PASS_START_WINDOW,
    FAILURES,
    STATE_ROWS
  }

  @ParameterizedTest
  @EnumSource(Source.class)
  @DisplayName("SC-IMPORT-053 à la borne : accepté ; au-delà : refusé sans lire la suite")
  void bounded(Source source) {
    switch (source) {
      case TRANSFER_BODY -> transferBody();
      case RETRY_BODY -> retryBodyNeverRead();
      case ANNOUNCED_IN_DATABASE -> announcedInDatabase();
      case TRELLO_STREAM -> trelloStream();
      case TRELLO_CONTENT_LENGTH -> trelloContentLength();
      case TRELLO_ERROR_BODY -> trelloErrorBody();
      case TRELLO_HEADERS -> trelloHeaders();
      case ATTACHMENT_RESPONSE -> attachmentResponse();
      case FILES_PER_PASS -> filesPerPass();
      case PASS_START_WINDOW -> passStartWindow();
      case FAILURES -> failures();
      case STATE_ROWS -> stateRows();
    }
  }

  private static byte[] body(int length) {
    String start = CREDENTIALS.substring(0, CREDENTIALS.length() - 1) + ",\"x\":\"";
    return (start + "a".repeat(length - start.length() - 2) + "\"}")
        .getBytes(StandardCharsets.UTF_8);
  }

  private void transferBody() {
    String path = base(BOARD_ID) + "/transfer";
    String atBound = new String(body(MAX_BODY), StandardCharsets.UTF_8);
    assertThat(send(request("POST", path, ALICE, atBound)).statusCode()).isEqualTo(200);

    var beyond =
        send(request("POST", path, ALICE, new String(body(MAX_BODY + 1), StandardCharsets.UTF_8)));
    assertThat(beyond.statusCode()).isEqualTo(400);
    assertThat(tree(beyond.body())).isEqualTo(tree(INVALID_JSON));

    // 5 Mio annoncés, 64 Kio et 1 Kio envoyés : la réponse n'attend pas le reste.
    assertThat(raw(path, ALICE, 5L * MIB, body(MAX_BODY + 1024)))
        .startsWith("HTTP/1.1 400")
        .contains("JSON invalide.");
  }

  private void retryBodyNeverRead() {
    assertThat(raw(base(BOARD_ID) + "/retry", ALICE, 5L * MIB, new byte[0]))
        .startsWith("HTTP/1.1 200");
  }

  private void announcedInDatabase() {
    long atBound = file(1);
    set(atBound, "bytes = " + MAX_FILE);
    long beyond = file(2);
    set(beyond, "bytes = " + (MAX_FILE + 1));
    trello(ok("contenu"));

    pass();

    assertRow(atBound, "done", null);
    assertRow(beyond, "failed", TOO_BIG);
    assertThat(downloads()).isEqualTo(1);
  }

  private long stream(int n, String tail) {
    TrelloSimulator.routeToStreams("trello.com");
    String url =
        "https://trello.com/1/cards/"
            + "c".repeat(24)
            + "/attachments/"
            + trelloId(n)
            + "/download/"
            + tail;
    return file(BOARD_ID, CARD, n, "s" + n + ".bin", url);
  }

  private void trelloStream() {
    long atBound = stream(1, String.valueOf(MAX_FILE));
    pass();
    assertRow(atBound, "done", null);
    assertThat(ATTACHMENT.calls().getFirst().fileSize()).isEqualTo(MAX_FILE);

    long beyond = stream(2, String.valueOf(MAX_FILE + 1));
    pass();
    assertRow(beyond, "failed", TOO_BIG);

    long before = TrelloSimulator.streamedBytes();
    long huge = stream(3, "" + 4L * MAX_FILE);
    pass();
    assertRow(huge, "failed", TOO_BIG);
    assertThat(TrelloSimulator.streamedBytes() - before)
        .as("flux coupé : octets que le serveur a pu envoyer")
        .isLessThan(MAX_FILE + 32L * MIB);
    assertThat(ATTACHMENT.calls()).hasSize(1);
  }

  private void trelloContentLength() {
    long atBound = stream(1, "announced/" + MAX_FILE);
    pass();
    assertRow(atBound, "done", null);

    long before = TrelloSimulator.streamedBytes();
    long beyond = stream(2, "announced/" + (MAX_FILE + 1));
    pass();
    assertRow(beyond, "failed", TOO_BIG);
    assertThat(TrelloSimulator.streamedBytes() - before).isLessThan(32L * MIB);
  }

  private void trelloErrorBody() {
    long id = stream(1, "status-404/" + MAX_FILE);

    pass();

    assertRow(id, "failed", "Introuvable sur Trello (supprimé ?)");
    assertThat(TrelloSimulator.streamedBytes()).isLessThan(32L * MIB);
  }

  private void trelloHeaders() {
    long usual = stream(1, "header-4096/10");
    pass();
    assertRow(usual, "done", null);

    long beyond = stream(2, "header-" + MIB + "/10");
    pass();
    assertRow(beyond, "failed", NETWORK);
  }

  private void attachmentResponse() {
    trello(ok("contenu"));
    long atBound = file(1);
    ATTACHMENT.script(Reply.padded(MAX_BODY));
    pass();
    assertRow(atBound, "done", null);

    long beyond = file(2);
    ATTACHMENT.script(Reply.padded(MAX_BODY + 1));
    pass();
    assertRow(beyond, "failed", STORAGE);

    long huge = file(3);
    ATTACHMENT.script(Reply.padded(64L * MIB));
    pass();
    assertRow(huge, "failed", STORAGE);
    assertThat(ATTACHMENT.written()).as("réponse non vidée").isLessThan(32L * MIB);
  }

  private void filesPerPass() {
    // Annoncés trop gros : traités sans appel à Trello.
    files(1, 500, "pending", MAX_FILE + 1);
    JsonNode atBound = pass();
    assertThat(atBound.get("errors")).hasSize(500);
    assertThat(atBound.get("pending").asInt()).isZero();

    files(1001, 501, "pending", MAX_FILE + 1);
    RowProbe.reset();
    JsonNode beyond = pass();
    assertThat(beyond.get("errors")).hasSize(500);
    assertThat(beyond.get("pending").asInt()).isEqualTo(1);
    assertThat(RowProbe.rowsWith("url"))
        .isNotEmpty()
        .allSatisfy(n -> assertThat(n).isLessThanOrEqualTo(500));
    assertThat(downloads()).isZero();
  }

  private void passStartWindow() {
    trello(ok("contenu"));
    file(1);
    long second = file(2);
    ATTACHMENT.onCall(c -> CLOCK.advance(Duration.ofSeconds(39)));
    pass();
    assertRow(second, "done", null);

    long third = file(3);
    long fourth = file(4);
    ATTACHMENT.onCall(c -> CLOCK.advance(Duration.ofSeconds(40)));
    JsonNode pass = pass();
    assertRow(third, "done", null);
    assertRow(fourth, "pending", null);
    assertThat(retryAfter(pass)).isNull();
    assertThat(downloads()).isEqualTo(3);
  }

  private void failures() {
    files(1, 100, "failed", 10);
    assertThat(state().get("failures")).hasSize(100);

    files(101, 1, "failed", 10);
    files(1001, 2000, "failed", 10);
    RowProbe.reset();
    JsonNode state = state();
    assertThat(state.get("failures")).hasSize(100);
    assertThat(state.get("failed").asInt()).isEqualTo(2101);
    assertThat(RowProbe.rowsWith("name"))
        .isNotEmpty()
        .allSatisfy(n -> assertThat(n).isLessThanOrEqualTo(100));

    ImportDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.trello_import_file WHERE trello_id >= '" + trelloId(102) + "'"));
    Map<String, Object> last =
        ImportDatabase.query(
                "SELECT MAX(id) AS id FROM taskora.trello_import_file WHERE board_id = 7001")
            .getFirst();
    RowProbe.reset();
    JsonNode retried = retry();
    assertThat(retried.get("pending").asInt()).isEqualTo(100);
    assertThat(retried.get("failed").asInt()).isEqualTo(1);
    assertThat(retried.get("failures").get(0).get("id").asLong())
        .isEqualTo(((Number) last.get("id")).longValue());
    assertThat(RowProbe.rowsWith("name")).allSatisfy(n -> assertThat(n).isLessThanOrEqualTo(1));
  }

  private void stateRows() {
    files(1, 3000, "done", 10);
    files(5001, 100, "failed", 10);
    files(6001, 3000, "pending", 10);
    RowProbe.reset();

    assertThat(state().get("total").asInt()).isEqualTo(6100);

    assertThat(RowProbe.rowsWith("error")).containsExactly(100);
    assertThat(RowProbe.rowsWith("url")).allSatisfy(n -> assertThat(n).isZero());
  }
}
