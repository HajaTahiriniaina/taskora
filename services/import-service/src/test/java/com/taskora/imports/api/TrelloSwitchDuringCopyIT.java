package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.adapter.out.persistence.JdbcFileInvariants;
import com.taskora.imports.support.FakeAttachment.Reply;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.TransferTestBase;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-024 (critique) — commutation pendant une copie : Symfony finit ou abandonne le fichier
 * qu'une passe d'import-service est en train de copier (R-I5 : une copie double au plus).
 */
class TrelloSwitchDuringCopyIT extends TransferTestBase {
  @Autowired JdbcClient jdbc;

  /** Ce que laisse Symfony : sa pièce jointe et la ligne {@code done}. */
  private static long symfonyAttaches(long fileId) {
    ImportDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at,"
                + " card_id, uploader_id) SELECT name, CONCAT('2026/12/symfony/', id),"
                + " 'application/octet-stream', 7, date, card_id, uploader_id FROM"
                + " taskora.trello_import_file WHERE id = "
                + fileId));
    long attachment =
        ImportDatabase.count(
            "SELECT id FROM taskora.attachment WHERE storage_key = ?", "2026/12/symfony/" + fileId);
    set(fileId, "status = 'done', error = NULL, attachment_id = " + attachment);
    return attachment;
  }

  private JsonNode passDuringSwitch() {
    HttpResponse<String> r = transfer(BOARD_ID);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    assertThat(claims()).as("prises restantes").isZero();
    return JSON.readTree(r.body());
  }

  @ParameterizedTest(name = "[{index}] attachment répond {0}")
  @ValueSource(strings = {"succès", "500", "503", "réponse perdue"})
  @DisplayName(
      "SC-IMPORT-024 Symfony marque done pendant la copie : sa ligne n'est pas réécrite, une copie"
          + " double au plus, ni prise restante ni 500")
  void doneBySymfonyDuringTheCopy(String answer) {
    long id = file(1);
    trello(ok("contenu"));
    switch (answer) {
      case "500" -> ATTACHMENT.script(Reply.of(500));
      case "503" -> ATTACHMENT.script(Reply.of(503));
      case "réponse perdue" -> ATTACHMENT.script(Reply.lost());
      default -> {}
    }
    AtomicLong symfony = new AtomicLong();
    ATTACHMENT.onCall(c -> symfony.set(symfonyAttaches(id)));

    JsonNode pass = passDuringSwitch();

    assertRow(id, "done", null);
    assertThat(((Number) row(id).get("attachment_id")).longValue()).isEqualTo(symfony.get());
    assertThat(pass.get("transferred")).isEmpty();
    assertThat(pass.get("errors")).isEmpty();
    assertThat(pass.get("done").asInt()).isEqualTo(1);
    assertThat(attachments()).isBetween(1L, 2L);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-024 Symfony finit toute la file pendant la copie du premier : un seul double, rien"
          + " d'autre recopié")
  void symfonyFinishesTheQueueDuringTheCopy() {
    List<Long> ids = List.of(file(1), file(2), file(3));
    trello(ok("contenu"));
    List<Long> symfony = new ArrayList<>();
    ATTACHMENT.onCall(c -> ids.forEach(id -> symfony.add(symfonyAttaches(id))));

    JsonNode pass = passDuringSwitch();

    assertThat(pass.get("done").asInt()).isEqualTo(3);
    assertThat(downloads()).isEqualTo(1);
    assertThat(ATTACHMENT.calls()).hasSize(1);
    for (int i = 0; i < ids.size(); i++) {
      assertThat(((Number) row(ids.get(i)).get("attachment_id")).longValue())
          .isEqualTo(symfony.get(i));
    }
    assertThat(attachments()).as("trois de Symfony, un double").isEqualTo(4);
  }

  @ParameterizedTest(name = "[{index}] attachment répond {0}")
  @ValueSource(strings = {"succès", "500", "503"})
  @DisplayName(
      "SC-IMPORT-024 Symfony abandonne le fichier pendant la copie : la ligne supprimée ne revient"
          + " pas, ni prise restante ni 500")
  void abandonedBySymfonyDuringTheCopy(String answer) {
    long id = file(1);
    long other = file(2);
    trello(ok("contenu"));
    if (!"succès".equals(answer)) {
      ATTACHMENT.script(Reply.of(Integer.parseInt(answer)));
    }
    ATTACHMENT.onCall(c -> {
      if (("trello-file-" + id).equals(c.header("idempotency-key"))) {
        ImportDatabase.rootExecute(
            List.of("DELETE FROM taskora.trello_import_file WHERE id = " + id));
      }
    });

    JsonNode pass = passDuringSwitch();

    assertThat(
            ImportDatabase.count(
                "SELECT COUNT(*) FROM taskora.trello_import_file WHERE id = ?", id))
        .isZero();
    assertThat(pass.get("total").asInt()).isEqualTo(1);
    assertThat(pass.get("failed").asInt()).isZero();
    assertThat(pass.get("errors")).isEmpty();
    assertThat(pass.get("transferred"))
        .as("seul l'autre fichier est annoncé copié")
        .hasSize("503".equals(answer) ? 0 : 1);
    assertRow(other, "503".equals(answer) ? "pending" : "done", null);
  }

  @ParameterizedTest(name = "[{index}] retour par {0}")
  @ValueSource(strings = {"une passe", "un abandon"})
  @DisplayName(
      "SC-IMPORT-024 prises expirées d'une passe morte (ligne finie, supprimée ou en attente par"
          + " Symfony) : nettoyées au retour, V-I7 à 0")
  void deadPassClaimsCleanedOnReturn(String way) {
    long done = file(1);
    long removed = file(2);
    long pending = file(3);
    for (long id : new long[] {done, removed, pending}) {
      claim(id, -3600, "morte");
    }
    symfonyAttaches(done);
    ImportDatabase.rootExecute(
        List.of("DELETE FROM taskora.trello_import_file WHERE id = " + removed));
    JdbcFileInvariants invariants = new JdbcFileInvariants(jdbc);
    Map<String, Long> before = invariants.counters();
    assertThat(before.get("V-I7.prises_expirees")).isEqualTo(3);
    trello(ok("contenu"));

    if ("une passe".equals(way)) {
      pass();
      assertRow(pending, "done", null);
    } else {
      HttpResponse<String> r = send(request("DELETE", base(BOARD_ID), ALICE, null));
      assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    assertThat(invariants.counters().get("V-I7.prises_expirees")).isZero();
    assertThat(claims()).isZero();
  }
}
