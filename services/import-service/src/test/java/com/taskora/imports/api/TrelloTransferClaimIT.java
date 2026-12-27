package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.FakeAttachment.Reply;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.TransferTestBase;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-021, 022 (critiques) et 054 — prise unique d'un fichier. */
class TrelloTransferClaimIT extends TransferTestBase {
  private static final String OTHER = "11111111-1111-1111-1111-111111111111";

  @Test
  @DisplayName("SC-IMPORT-054 tout est pris : rien copié, retryAfter 5")
  void everythingClaimed() {
    long first = file(1);
    long second = file(2);
    claim(first, 120, OTHER);
    claim(second, 120, OTHER);
    trello(ok("contenu"));

    JsonNode pass = pass();

    assertThat(retryAfter(pass)).isEqualTo(5);
    assertThat(pass.get("pending").asInt()).isEqualTo(2);
    assertThat(downloads()).isZero();
    assertThat(claims()).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-054 ligne prise ignorée, prise expirée reprise, prise d'un done supprimée")
  void claimStates() {
    long claimed = file(1);
    claim(claimed, 120, OTHER);
    long expired = file(2);
    claim(expired, -1, OTHER);
    long done = file(3);
    set(done, "status = 'done'");
    claim(done, -1, OTHER);
    trello(ok("contenu"));

    pass();

    assertRow(claimed, "pending", null);
    assertRow(expired, "done", null);
    assertThat(downloads()).isEqualTo(1);
    assertThat(ImportDatabase.query("SELECT file_id FROM `import`.file_claim"))
        .extracting(r -> ((Number) r.get("file_id")).longValue())
        .containsExactly(claimed);
  }

  @Test
  @DisplayName("SC-IMPORT-054 prise perdue pendant la copie : done n'est pas écrit")
  void lostClaimWritesNothing() {
    long id = file(1);
    trello(ok("contenu"));
    ATTACHMENT.onCall(c ->
        ImportDatabase.rootExecute(
            List.of(
                "UPDATE `import`.file_claim SET owner = '"
                    + OTHER
                    + "', claimed_until = UTC_TIMESTAMP(3) + INTERVAL 120 SECOND"
                    + " WHERE file_id = "
                    + id)));

    pass();

    assertRow(id, "pending", null);
    assertThat(row(id).get("attachment_id")).isNull();
    assertThat(ImportDatabase.query("SELECT owner FROM `import`.file_claim"))
        .extracting(r -> r.get("owner"))
        .containsExactly(OTHER);
  }

  @Test
  @DisplayName("SC-IMPORT-022 réponse perdue après la copie : reprise, une seule pièce jointe")
  void lostReply() {
    long id = file(1);
    trello(ok("contenu"));
    ATTACHMENT.script(Reply.lost());

    JsonNode first = pass();

    assertThat(retryAfter(first)).isEqualTo(10);
    assertRow(id, "pending", null);
    assertThat(claims()).isZero();

    pass();

    assertRow(id, "done", null);
    assertThat(row(id).get("attachment_id")).isNotNull();
    assertThat(attachments()).isEqualTo(1);
    assertThat(ATTACHMENT.calls())
        .extracting(c -> c.header("idempotency-key"))
        .containsExactly("trello-file-" + id, "trello-file-" + id);
  }

  @Test
  @DisplayName("SC-IMPORT-022 coupure entre la copie et done : une seule pièce jointe")
  void failureBeforeDone() {
    long id = file(1);
    trello(ok("contenu"));
    ImportDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER taskora.test_t2_done BEFORE UPDATE ON taskora.trello_import_file FOR"
                + " EACH ROW IF NEW.status = 'done' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT"
                + " = 'panne de test'; END IF"));
    HttpResponse<String> first;
    try {
      first = transfer(BOARD_ID);
    } finally {
      ImportDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.test_t2_done"));
    }
    assertThat(first.statusCode()).as(first.body()).isEqualTo(500);
    assertRow(id, "pending", null);
    assertThat(claims()).isZero();

    pass();

    assertRow(id, "done", null);
    assertThat(attachments()).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-IMPORT-022 pièce jointe supprimée entre-temps : done sans identifiant")
  void attachmentAlreadyDeleted() {
    long id = file(1);
    trello(ok("contenu"));
    ATTACHMENT.script(
        Reply.of(200, "{\"attachmentId\":999999999,\"key\":\"2026/12/x/y\",\"image\":false}"));

    JsonNode pass = pass();

    assertRow(id, "done", null);
    assertThat(row(id).get("attachment_id")).isNull();
    assertThat(pass.get("transferred")).hasSize(1);
    assertThat(claims()).isZero();
  }

  /** Passe en boucle, comme le front, jusqu'à ce qu'il ne reste rien. */
  private int drain() {
    long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
    int transferred = 0;
    while (true) {
      JsonNode pass = pass();
      transferred += pass.get("transferred").size();
      if (pass.get("pending").asInt() == 0) {
        return transferred;
      }
      assertThat(System.nanoTime()).as("la file ne se vide pas").isLessThan(limit);
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
    }
  }

  @Test
  @DisplayName("SC-IMPORT-021 vingt fichiers, deux boucles simultanées : vingt copies")
  void twoLoops() {
    for (int n = 1; n <= 20; n++) {
      file(n);
    }
    trello(ok("contenu"));
    int transferred;
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var a = CompletableFuture.supplyAsync(this::drain, executor);
      var b = CompletableFuture.supplyAsync(this::drain, executor);
      transferred = a.join() + b.join();
    }

    assertThat(transferred).isEqualTo(20);
    assertThat(downloads()).isEqualTo(20);
    assertThat(ATTACHMENT.calls())
        .extracting(c -> c.header("idempotency-key"))
        .hasSize(20)
        .doesNotHaveDuplicates();
    assertThat(attachments()).isEqualTo(20);
    assertThat(claims()).isZero();
  }

  @RepeatedTest(20)
  @DisplayName("SC-IMPORT-021 deux prises concurrentes sur la même ligne : une seule copie")
  void sameRowTwice() {
    long id = file(1);
    trello(ok("contenu"));
    List<HttpResponse<String>> responses = new ArrayList<>();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var a = CompletableFuture.supplyAsync(() -> transfer(BOARD_ID), executor);
      var b = CompletableFuture.supplyAsync(() -> transfer(BOARD_ID), executor);
      responses.add(a.join());
      responses.add(b.join());
    }

    assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200);
    assertThat(downloads()).isEqualTo(1);
    assertThat(ATTACHMENT.calls()).hasSize(1);
    assertThat(attachments()).isEqualTo(1);
    assertRow(id, "done", null);
    assertThat(claims()).isZero();
  }
}
