package com.taskora.attachment.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;

/**
 * Import T2 (docs/ci/requests/import-t2.md IT2-2) — interrupteur {@code
 * ATTACHMENT_GRANT_TRELLO_FILES} du vrai {@code 10-taskora-init.sh}, rejoué dans le conteneur :
 * droits par colonne sur {@code card} et {@code comment} exactement ceux du §4 de l'ordre de
 * travail à {@code on}, retirés par tout rejeu sans « on », valeur inconnue refusée sans rien
 * changer.
 */
class AttachmentTrelloGrantIT {
  private static final String SWITCH = "ATTACHMENT_GRANT_TRELLO_FILES";
  private static final String SCRIPT = "/docker-entrypoint-initdb.d/10-taskora-init.sh";

  private static final List<String> CLOSED =
      List.of(
          "card board_id SELECT",
          "card deleted_at SELECT",
          "card id SELECT",
          "card list_id SELECT");

  private static final List<String> OPEN =
      List.of(
          "card board_id SELECT",
          "card cover UPDATE",
          "card cover_attachment_id SELECT",
          "card cover_attachment_id UPDATE",
          "card deleted_at SELECT",
          "card description SELECT",
          "card description UPDATE",
          "card id SELECT",
          "card list_id SELECT",
          "comment card_id SELECT",
          "comment content SELECT",
          "comment content UPDATE",
          "comment id SELECT");

  @AfterAll
  static void closeAgain() throws IOException, InterruptedException {
    init("off");
  }

  private static ExecResult init(String value) throws IOException, InterruptedException {
    return AttachmentDatabase.container().execInContainer("env", SWITCH + "=" + value, SCRIPT);
  }

  private static List<String> cardAndCommentColumns() {
    return AttachmentDatabase.query(
            "SELECT TABLE_NAME, COLUMN_NAME, PRIVILEGE_TYPE FROM"
                + " information_schema.COLUMN_PRIVILEGES WHERE GRANTEE = ? AND TABLE_SCHEMA ="
                + " 'taskora' AND TABLE_NAME IN ('card', 'comment')",
            "'attachment'@'%'")
        .stream()
        .map(r -> r.values().stream().map(String::valueOf).collect(Collectors.joining(" ")))
        .sorted()
        .toList();
  }

  @Test
  @DisplayName("IT2-2 on : droits exacts, y compris au second passage ; off : retirés")
  void onThenOff() throws Exception {
    for (int pass = 1; pass <= 2; pass++) {
      ExecResult on = init("on");
      assertThat(on.getExitCode()).as(on.getStderr()).isZero();
      assertThat(on.getStdout()).contains("fichiers Trello : on");
      assertThat(cardAndCommentColumns()).as("passage %d", pass).isEqualTo(OPEN);
    }
    ExecResult off = init("off");
    assertThat(off.getExitCode()).as(off.getStderr()).isZero();
    assertThat(off.getStdout()).contains("fichiers Trello : off");
    assertThat(cardAndCommentColumns()).isEqualTo(CLOSED);
  }

  @Test
  @DisplayName("IT2-2 valeur autre que on ou off : script en échec, droits inchangés")
  void unknownValueRefused() throws Exception {
    assertThat(init("on").getExitCode()).isZero();
    ExecResult result = init("oui");
    assertThat(result.getExitCode()).isNotZero();
    assertThat(result.getStderr()).contains(SWITCH + " doit valoir on ou off");
    assertThat(cardAndCommentColumns()).isEqualTo(OPEN);
  }
}
