package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.AbandonLocksTestBase;
import com.taskora.imports.support.JdbcGates;
import com.taskora.imports.support.JdbcGates.Gate;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-IMPORT-064 et SC-IMPORT-021 (critiques) — la prise d'une page ne verrouille que sa page (revue
 * T2, M1) et ne s'interbloque pas avec la fin d'un transfert (M2).
 */
class TrelloAbandonLocksIT extends AbandonLocksTestBase {

  @ParameterizedTest(name = "[{index}] {0} en cours sur 7002")
  @ValueSource(strings = {"INSERT", "UPDATE"})
  @DisplayName(
      "SC-IMPORT-064 une écriture non validée d'un autre tableau ne fait pas attendre « Laisser sur"
          + " Trello »")
  void abandonDoesNotWaitForAnotherBoard(String kind) {
    largeQueue(500);
    JdbcGates.lockWaitTimeout(3);
    Connection other = openTransaction(otherBoardWrite(kind));
    try {
      long waits = JdbcGates.rowLockWaits();

      HttpResponse<String> response = abandon(BOARD_ID);

      assertNoSqlError();
      assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
      assertThat(JdbcGates.rowLockWaits()).as("attentes de verrou").isEqualTo(waits);
    } finally {
      rollback(other);
    }
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(items(BOARD.requests().getFirst())).hasSize(500);
    assertThat(queued()).isZero();
    assertThat(claims()).isZero();
  }

  @ParameterizedTest(name = "[{index}] {0} sur 7002 pendant la prise")
  @ValueSource(strings = {"INSERT", "UPDATE"})
  @DisplayName(
      "SC-IMPORT-064 pendant la prise d'une page, l'écriture d'une ligne d'un autre tableau n'attend"
          + " pas")
  void anotherBoardDoesNotWaitForTheClaim(String kind) {
    largeQueue(500);
    Gate claim = JdbcGates.gate(JdbcGates.CLAIM);
    CompletableFuture<HttpResponse<String>> abandon = async(() -> abandon(BOARD_ID));
    claim.awaitArrival();
    // La prise reste en cours tant que la prise tierce du dernier fichier n'est pas annulée.
    Connection holder =
        openTransaction(
            "INSERT INTO `import`.file_claim (file_id, claimed_until, owner) VALUES ("
                + fileId(500)
                + ", UTC_TIMESTAMP(3) + INTERVAL 120 SECOND, 'tiers')");
    String refused;
    try {
      claim.open();
      assertThat(JdbcGates.awaitLockWaitOrEnd(abandon)).as("prise en cours").isTrue();

      refused = writeWithoutWaiting(otherBoardWrite(kind));
    } finally {
      rollback(holder);
    }

    assertThat(refused).as("écriture sur 7002 pendant la prise").isNull();
    assertOk(abandon);
    assertThat(queued()).isZero();
    assertThat(claims()).isZero();
  }

  @ParameterizedTest(name = "[{index}] file de 5 000 lignes : {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "SC-IMPORT-021 fichier pris par un transfert entre la lecture de la page et sa prise, terminé"
          + " pendant la prise : ni interblocage ni 500, une copie, aucun lien")
  void transferEndingDuringTheClaim(boolean large) {
    if (large) {
      largeQueue(500);
    } else {
      files(1, 5, "pending", 10);
    }
    // Seul le fichier 3 est à copier ; les autres de la page sont des échecs à laisser sur Trello.
    long copied = fileId(3);
    int mine = large ? 500 : 5;
    for (int n = 1; n <= mine; n++) {
      if (n != 3) {
        set(fileId(n), "status = 'failed', error = 'x'");
      }
    }
    trello(ok("contenu"));

    Gate claim = JdbcGates.gate(JdbcGates.CLAIM);
    CompletableFuture<HttpResponse<String>> abandon = async(() -> abandon(BOARD_ID));
    claim.awaitArrival();
    Gate done = JdbcGates.gate(JdbcGates.MARK_DONE);
    CompletableFuture<HttpResponse<String>> transfer = async(() -> transfer(BOARD_ID));
    done.awaitArrival();
    claim.open();
    JdbcGates.awaitLockWaitOrEnd(abandon);
    done.open();

    assertOk(transfer);
    assertOk(abandon);
    assertThat(downloads()).isEqualTo(1);
    assertThat(ATTACHMENT.calls()).hasSize(1);
    assertThat(attachments()).isEqualTo(1);
    assertRow(copied, "done", null);
    assertThat(row(copied).get("attachment_id")).isNotNull();
    assertThat(claims()).isZero();
    assertThat(queued()).isZero();
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(items(BOARD.requests().getFirst()))
        .hasSize(mine - 1)
        .noneMatch(item -> item.contains(trelloId(3)));
  }
}
