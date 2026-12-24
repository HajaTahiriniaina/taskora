package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImportTestBase;
import com.taskora.attachment.support.Wire;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-058 (critique) et SC-IMPORT-022 — une clé, une pièce jointe, un résultat. */
class TrelloImportIdempotencyIT extends TrelloImportTestBase {

  @Test
  @DisplayName("SC-IMPORT-022 rejeu : 200, même résultat, corps non lu, stockage non touché")
  void replayDoesNotReadTheBody() {
    Copy copy = Copy.of(CARD);
    copy.file(T2Images.png(30, 30));
    Imported first = copy(copy);
    State before = state();
    T4Storage.reset();

    try (Wire wire = copy.open(port, copy.length())) {
      assertThat(imported(wire.answer(Duration.ofSeconds(10)), 200)).isEqualTo(first);
    }
    assertThat(imported(copy.send(port), 200)).isEqualTo(first);

    assertThat(T4Storage.calls()).isEmpty();
    assertThat(state()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-IMPORT-022 rejeu après suppression de la pièce jointe : le résultat enregistré")
  void replayAfterDeletion() {
    Copy copy = Copy.of(CARD);
    Imported first = copy(copy);
    AttachmentDatabase.rootExecute(
        List.of("DELETE FROM taskora.attachment WHERE id = " + first.attachmentId()));
    assertThat(imported(copy.send(port), 200)).isEqualTo(first);
    assertThat(T2Data.rows(CARD)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"boardId", "cardId", "trelloId"})
  @DisplayName("SC-IMPORT-058 même clé pour une autre cible : 409 sans lire le corps, rien d'écrit")
  void sameKeyOtherTargetConflicts(String field) {
    Copy first = Copy.of(CARD);
    copy(first);
    State before = state();

    Copy other = Copy.of(first.fileId, BOARD, CARD);
    other.set(field, "trelloId".equals(field) ? "f".repeat(24) : "9502");
    String target = other.headers.get("X-Import-Target");
    String[] parts = target.split("/");
    switch (field) {
      case "boardId" -> parts[0] = "9502";
      case "cardId" -> parts[1] = "9502";
      default -> parts[2] = "f".repeat(24);
    }
    other.headers.put("X-Import-Target", String.join("/", parts));

    try (Wire wire = other.open(port, other.length())) {
      Wire.Answer answer = wire.answer(Duration.ofSeconds(10));
      assertThat(answer.status()).as(answer.body()).isEqualTo(409);
      assertThat(answer.json().get("error").asString())
          .isEqualTo("Clé d'idempotence déjà utilisée pour un autre fichier.");
    }
    assertThat(state()).isEqualTo(before);
  }

  @RepeatedTest(20)
  @DisplayName("SC-IMPORT-058 5 envois simultanés de la même clé : une pièce, un original")
  void fiveSimultaneousSends() {
    Copy copy = Copy.of(CARD);
    copy.file(T2Images.noisePng(700, 700));
    Set<String> objects = storage().keys();
    long attachments = T2Data.attachmentCount();

    List<Wire.Answer> answers = new ArrayList<>();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<CompletableFuture<Wire.Answer>> sends = new ArrayList<>();
      for (int i = 0; i < 5; i++) {
        sends.add(CompletableFuture.supplyAsync(() -> copy.send(port), executor));
      }
      sends.forEach(f -> answers.add(f.join()));
    }

    assertThat(answers)
        .extracting(Wire.Answer::status)
        .containsExactlyInAnyOrder(201, 200, 200, 200, 200);
    assertThat(answers)
        .extracting(a -> a.json().toString())
        .containsOnly(answers.getFirst().json().toString());
    assertThat(T2Data.attachmentCount()).isEqualTo(attachments + 1);
    assertThat(TrelloImport.receipts(copy.fileId)).isEqualTo(1);
    Set<String> added = new TreeSet<>(storage().keys());
    added.removeAll(objects);
    assertThat(added).hasSize(2);
    assertThat(added).filteredOn(k -> k.endsWith("/thumb.webp")).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-058 reçu validé par un autre entre-temps : objets du perdant supprimés, résultat du gagnant")
  void loserReturnsTheWinner() {
    Copy copy = Copy.of(CARD);
    copy.file(T2Images.noisePng(700, 700));
    String winnerKey = "2026/12/" + "a".repeat(32) + "/gagnant.png";
    AttachmentDatabase.rootExecute(List.of("DELETE FROM taskora.attachment WHERE id = 990001"));
    Set<String> objects = storage().keys();
    boolean[] done = {false};
    // Le gagnant valide pendant que le perdant écrit ses objets, donc avant sa transaction.
    T4Storage.probe(method -> {
      if ("put".equals(method) && !done[0]) {
        done[0] = true;
        AttachmentDatabase.rootExecute(
            List.of(
                "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size,"
                    + " created_at, card_id) VALUES (990001, 'note.txt', '"
                    + winnerKey
                    + "', 'image/png', 1, '2026-05-04 12:34:56', "
                    + CARD
                    + ")",
                "INSERT INTO attachment.import_file_receipt (file_id, board_id, card_id,"
                    + " trello_id, attachment_id, storage_key, image, created_at) VALUES ("
                    + copy.fileId
                    + ", "
                    + BOARD
                    + ", "
                    + CARD
                    + ", '"
                    + TrelloImport.trelloId(copy.fileId)
                    + "', 990001, '"
                    + winnerKey
                    + "', 1, UTC_TIMESTAMP(6))"));
      }
    });

    Imported result = imported(copy.send(port), 200);

    assertThat(done[0]).as("le stockage a été appelé").isTrue();
    assertThat(result).isEqualTo(new Imported(990001, winnerKey, true));
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(storage().keys()).isEqualTo(objects);
  }
}
