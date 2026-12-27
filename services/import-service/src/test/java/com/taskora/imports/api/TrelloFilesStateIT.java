package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.TransferTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-014 (partie retry) — état de la file et remise en attente. */
class TrelloFilesStateIT extends TransferTestBase {

  @Test
  @DisplayName("SC-IMPORT-014 file vide : état exact de Symfony")
  void emptyState() {
    assertThat(state())
        .isEqualTo(
            tree(
                "{\"pending\":0,\"done\":0,\"failed\":0,\"total\":0,\"pendingBytes\":0,"
                    + "\"failures\":[]}"));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-014 état : compteurs, octets en attente seuls, échecs par id, ce tableau seul")
  void mixedState() {
    file(1);
    set(file(2), "bytes = 1000, status = 'done'");
    long first = file(BOARD_ID, CARD_2, 3, "a/é.pdf");
    set(first, "bytes = 500, status = 'failed', error = 'Plus de 100 Mo'");
    long second = file(4);
    set(second, "status = 'failed', error = NULL");
    set(file(5), "bytes = 32");
    file(OTHER_BOARD_ID, 70020, 6, "autre.bin");

    JsonNode state = state();

    assertThat(state)
        .isEqualTo(
            tree(
                "{\"pending\":2,\"done\":1,\"failed\":2,\"total\":5,\"pendingBytes\":42,"
                    + "\"failures\":[{\"id\":"
                    + first
                    + ",\"name\":\"a/é.pdf\",\"error\":\"Plus de 100 Mo\",\"cardId\":70011},"
                    + "{\"id\":"
                    + second
                    + ",\"name\":\"f4.bin\",\"error\":null,\"cardId\":70010}]}"));
    assertThat(state.propertyNames())
        .containsExactly("pending", "done", "failed", "total", "pendingBytes", "failures");
    assertThat(state.get("failures").get(0).propertyNames())
        .containsExactly("id", "name", "error", "cardId");
  }

  @Test
  @DisplayName("SC-IMPORT-014 retry : les 2 échecs repassent en attente, erreur effacée")
  void retryTwoFailures() {
    long first = file(1);
    set(first, "status = 'failed', error = 'x'");
    long second = file(2);
    set(second, "status = 'failed', error = 'y'");
    long done = file(3);
    set(done, "status = 'done'");
    long other = file(OTHER_BOARD_ID, 70020, 4, "autre.bin");
    set(other, "status = 'failed', error = 'z'");

    assertThat(retry())
        .isEqualTo(
            tree(
                "{\"pending\":2,\"done\":1,\"failed\":0,\"total\":3,\"pendingBytes\":20,"
                    + "\"failures\":[]}"));

    assertRow(first, "pending", null);
    assertRow(second, "pending", null);
    assertRow(done, "done", null);
    assertRow(other, "failed", "z");
    assertThat(downloads()).isZero();
  }
}
