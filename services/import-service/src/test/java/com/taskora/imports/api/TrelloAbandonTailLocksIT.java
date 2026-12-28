package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.AbandonLocksTestBase;
import com.taskora.imports.support.FakeBoard;
import com.taskora.imports.support.JdbcGates;
import com.taskora.imports.support.JdbcGates.Gate;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-IMPORT-064 et SC-IMPORT-021 (critiques) — la fin d'une page de « Laisser sur Trello »
 * (suppression des lignes puis libération des prises, une transaction) face aux autres écritures.
 */
class TrelloAbandonTailLocksIT extends AbandonLocksTestBase {

  private static void queue(boolean large, int mine) {
    if (large) {
      largeQueue(mine);
    } else {
      files(1, mine, "pending", 10);
      otherBoardFiles(10_000, 3);
      analyze();
    }
  }

  @ParameterizedTest(name = "[{index}] {0} en cours sur 7002")
  @ValueSource(strings = {"INSERT", "UPDATE"})
  @DisplayName(
      "SC-IMPORT-064 la suppression d'une page n'attend pas une écriture non validée d'un autre"
          + " tableau")
  void tailDoesNotWaitForAnotherBoard(String kind) {
    queue(true, 500);
    JdbcGates.lockWaitTimeout(3);
    Gate delete = JdbcGates.gate(JdbcGates.DELETE_ABANDONED);
    CompletableFuture<HttpResponse<String>> abandon = async(() -> abandon(BOARD_ID));
    delete.awaitArrival();
    Connection other = openTransaction(otherBoardWrite(kind));
    try {
      delete.open();

      assertOk(abandon);
    } finally {
      rollback(other);
    }
    assertThat(queued()).isZero();
    assertThat(claims()).isZero();
  }

  @ParameterizedTest(name = "[{index}] file de 5 000 lignes : {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "SC-IMPORT-064 transaction de suppression ouverte : les écritures de file et de prise d'un"
          + " autre tableau n'attendent pas")
  void anotherBoardDoesNotWaitForTheTail(boolean large) {
    queue(large, 500);
    long otherFile = fileId(10_000);
    Gate commit = JdbcGates.gate(JdbcGates.COMMIT);
    CompletableFuture<HttpResponse<String>> abandon = async(() -> abandon(BOARD_ID));
    commit.awaitArrival();

    List<String> refused = new ArrayList<>();
    for (String sql :
        List.of(
            otherBoardWrite("UPDATE"),
            otherBoardWrite("INSERT"),
            "INSERT INTO `import`.file_claim (file_id, claimed_until, owner) VALUES ("
                + otherFile
                + ", UTC_TIMESTAMP(3) + INTERVAL 120 SECOND, 'tiers')",
            "DELETE FROM `import`.file_claim WHERE file_id = " + otherFile)) {
      String error = writeWithoutWaiting(sql);
      if (error != null) {
        refused.add(error + " [" + sql.substring(0, 40) + "]");
      }
    }
    commit.open();

    assertThat(refused).as("écritures sur 7002 pendant la suppression").isEmpty();
    assertOk(abandon);
  }

  /** Transfert du fichier 3 retenu chez attachment ; les autres de la file sont des échecs. */
  private CompletableFuture<HttpResponse<String>> heldTransfer(
      boolean large, CountDownLatch answer) {
    queue(large, 5);
    for (int n : new int[] {1, 2, 4, 5}) {
      set(fileId(n), "status = 'failed', error = 'x'");
    }
    trello(ok("contenu"));
    CountDownLatch called = new CountDownLatch(1);
    ATTACHMENT.onCall(c -> {
      called.countDown();
      await(answer);
    });
    CompletableFuture<HttpResponse<String>> transfer = async(() -> transfer(BOARD_ID));
    await(called);
    return transfer;
  }

  private static String gateAt(String point) {
    return "RELEASE".equals(point) ? JdbcGates.RELEASE_ALL : JdbcGates.COMMIT;
  }

  private static void await(CountDownLatch latch) {
    try {
      assertThat(latch.await(60, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private void assertCopiedOnceAndRestLeft() {
    assertThat(downloads()).isEqualTo(1);
    assertThat(attachments()).isEqualTo(1);
    assertRow(fileId(3), "done", null);
    assertThat(queued()).isZero();
    assertThat(claims()).isZero();
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(items(BOARD.requests().getFirst()))
        .hasSize(4)
        .noneMatch(item -> item.contains(trelloId(3)));
  }

  @ParameterizedTest(name = "[{index}] file de 5 000 lignes : {0}, porte {1}")
  @CsvSource({"false, RELEASE", "false, COMMIT", "true, RELEASE", "true, COMMIT"})
  @DisplayName(
      "SC-IMPORT-021 un autre fichier du tableau finit d'être copié pendant la suppression d'une"
          + " page : ni interblocage ni 500")
  void transferEndsWhileTailIsOpen(boolean large, String point) {
    CountDownLatch answer = new CountDownLatch(1);
    CompletableFuture<HttpResponse<String>> transfer = heldTransfer(large, answer);
    Gate open = JdbcGates.gate(gateAt(point));
    CompletableFuture<HttpResponse<String>> abandon = async(() -> abandon(BOARD_ID));
    open.awaitArrival();
    answer.countDown();
    JdbcGates.awaitLockWaitOrEnd(transfer);
    open.open();

    assertOk(transfer);
    assertOk(abandon);
    assertCopiedOnceAndRestLeft();
  }

  @ParameterizedTest(name = "[{index}] file de 5 000 lignes : {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "SC-IMPORT-021 une passe de transfert démarre pendant la suppression d'une page : ni"
          + " interblocage ni 500")
  void passStartsWhileTailIsOpen(boolean large) {
    queue(large, 5);
    // Prise d'une autre passe sur le premier fichier : avant la page, dans l'ordre des prises.
    long held = fileId(1);
    claim(held, 120, "tiers");
    Gate release = JdbcGates.gate(JdbcGates.RELEASE_ALL);
    CompletableFuture<HttpResponse<String>> abandon = async(() -> abandon(BOARD_ID));
    release.awaitArrival();
    trello(ok("contenu"));
    CompletableFuture<HttpResponse<String>> pass = async(() -> transfer(BOARD_ID));
    JdbcGates.awaitLockWaitOrEnd(pass);
    release.open();

    assertOk(pass);
    assertOk(abandon);
    assertThat(downloads()).isZero();
    assertThat(queued()).isEqualTo(1);
    assertThat(claims()).isEqualTo(1);
  }

  @ParameterizedTest(name = "[{index}] file de 5 000 lignes : {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "SC-IMPORT-021 la suppression d'une page démarre pendant l'écriture finale d'un autre fichier"
          + " du tableau : ni interblocage ni 500")
  void tailStartsWhileTransferEnds(boolean large) {
    CountDownLatch answer = new CountDownLatch(1);
    CompletableFuture<HttpResponse<String>> transfer = heldTransfer(large, answer);
    Gate delete = JdbcGates.gate(JdbcGates.DELETE_ABANDONED);
    CompletableFuture<HttpResponse<String>> abandon = async(() -> abandon(BOARD_ID));
    delete.awaitArrival();
    Gate done = JdbcGates.gate(JdbcGates.MARK_DONE);
    answer.countDown();
    done.awaitArrival();
    delete.open();
    JdbcGates.awaitLockWaitOrEnd(abandon);
    done.open();

    assertOk(transfer);
    assertOk(abandon);
    assertCopiedOnceAndRestLeft();
  }

  private void assertEveryLinkOnce() {
    assertThat(BOARD.requests()).hasSize(2);
    List<String> received = new ArrayList<>();
    for (FakeBoard.Received request : BOARD.requests()) {
      received.addAll(items(request));
    }
    assertThat(received).hasSize(700).doesNotHaveDuplicates();
    assertThat(queued()).isZero();
    assertThat(claims()).isZero();
  }

  @ParameterizedTest(name = "[{index}] file de 5 000 lignes : {0}, porte {1}")
  @CsvSource({"false, RELEASE", "false, COMMIT", "true, RELEASE", "true, COMMIT"})
  @DisplayName(
      "SC-IMPORT-064 un second « Laisser sur Trello » prend la page suivante pendant la suppression"
          + " de la première : ni interblocage ni 500")
  void secondAbandonClaimsDuringTheTail(boolean large, String point) {
    queue(large, 700);
    Gate firstDelete = JdbcGates.gate(JdbcGates.DELETE_ABANDONED);
    CompletableFuture<HttpResponse<String>> first = async(() -> abandon(BOARD_ID));
    firstDelete.awaitArrival();
    // La seconde a lu la page suivante (200 fichiers) et s'apprête à la prendre.
    Gate secondClaim = JdbcGates.gate(JdbcGates.CLAIM);
    CompletableFuture<HttpResponse<String>> second = async(() -> abandon(BOARD_ID));
    secondClaim.awaitArrival();
    Gate open = JdbcGates.gate(gateAt(point));
    firstDelete.open();
    open.awaitArrival();
    secondClaim.open();
    JdbcGates.awaitLockWaitOrEnd(second);
    open.open();

    assertOk(first);
    assertOk(second);
    assertEveryLinkOnce();
  }

  @ParameterizedTest(name = "[{index}] file de 5 000 lignes : {0}, en premier : {1}")
  @CsvSource({"false, FIRST", "false, SECOND", "true, FIRST", "true, SECOND"})
  @DisplayName(
      "SC-IMPORT-064 deux « Laisser sur Trello » suppriment leurs pages en même temps : ni"
          + " interblocage ni 500")
  void twoTailsOverlap(boolean large, String leading) {
    queue(large, 700);
    Gate firstDelete = JdbcGates.gate(JdbcGates.DELETE_ABANDONED);
    CompletableFuture<HttpResponse<String>> first = async(() -> abandon(BOARD_ID));
    firstDelete.awaitArrival();
    Gate secondDelete = JdbcGates.gate(JdbcGates.DELETE_ABANDONED);
    CompletableFuture<HttpResponse<String>> second = async(() -> abandon(BOARD_ID));
    secondDelete.awaitArrival();
    analyzeClaims();
    boolean firstLeads = "FIRST".equals(leading);
    Gate commit = JdbcGates.gate(JdbcGates.COMMIT);
    (firstLeads ? firstDelete : secondDelete).open();
    // La libération finale de la tête attend que l'autre ait fini : son ordre est ainsi fixé.
    Gate last = JdbcGates.gate(JdbcGates.RELEASE_ALL, commit.thread());
    (firstLeads ? secondDelete : firstDelete).open();
    CompletableFuture<HttpResponse<String>> follower = firstLeads ? second : first;
    JdbcGates.awaitLockWaitOrEnd(follower);
    commit.open();
    last.awaitArrival();
    assertOk(follower);
    last.open();

    assertOk(first);
    assertOk(second);
    assertEveryLinkOnce();
  }

  // Seule la première des deux requêtes peut finir ici : dans l'autre sens, l'issue varie.
  @Test
  @DisplayName(
      "SC-IMPORT-064 la libération finale d'une page croise la suppression de la page d'un second"
          + " « Laisser sur Trello » : ni interblocage ni 500")
  void lastReleaseCrossesAnotherTail() {
    queue(false, 700);
    Connection purge = holdPurge();
    Gate firstDelete = JdbcGates.gate(JdbcGates.DELETE_ABANDONED);
    CompletableFuture<HttpResponse<String>> first = async(() -> abandon(BOARD_ID));
    firstDelete.awaitArrival();
    Gate secondDelete = JdbcGates.gate(JdbcGates.DELETE_ABANDONED);
    CompletableFuture<HttpResponse<String>> second = async(() -> abandon(BOARD_ID));
    secondDelete.awaitArrival();
    analyzeClaims();

    // La requête qui finit : transaction validée, il lui reste sa libération finale.
    Gate commit = JdbcGates.gate(JdbcGates.COMMIT);
    firstDelete.open();
    Gate last = JdbcGates.gate(JdbcGates.RELEASE_ALL, commit.thread());
    commit.open();
    last.awaitArrival();
    // L'autre s'arrête entre sa suppression et sa libération.
    Gate release = JdbcGates.gate(JdbcGates.RELEASE_ALL);
    secondDelete.open();
    release.awaitArrival();
    last.open();
    JdbcGates.awaitLockWaitOrEnd(first);
    release.open();

    try {
      assertOk(first);
      assertOk(second);
    } finally {
      rollback(purge);
    }
    assertEveryLinkOnce();
  }
}
