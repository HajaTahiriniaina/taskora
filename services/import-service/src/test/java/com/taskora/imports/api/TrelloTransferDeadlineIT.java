package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.TransferTestBase;
import com.taskora.imports.support.TrelloSimulator;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-027 aux valeurs de production : le seul test qui attend 45 s réelles. */
class TrelloTransferDeadlineIT extends TransferTestBase {

  @Test
  @DisplayName("SC-IMPORT-027 Trello lent : réponse en 45 s, ligne en attente, reprise ensuite")
  void slowTrello() {
    long id = file(1);
    trello(dribble(Duration.ofSeconds(80)));
    long start = System.nanoTime();

    JsonNode first = pass();

    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .isBetween(Duration.ofSeconds(43), Duration.ofSeconds(50));
    assertThat(first.get("pending").asInt()).isEqualTo(1);
    assertThat(first.get("errors")).isEmpty();
    assertThat(row(id).get("status")).isEqualTo("pending");
    assertThat(claims()).isZero();

    TrelloSimulator.SERVER.resetAll();
    trello(ok("contenu"));
    pass();

    assertRow(id, "done", null);
  }
}
