package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.CommitFault;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImportTestBase;
import com.taskora.attachment.support.Wire;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/**
 * SC-IMPORT-060 (critique), B1 de la revue : une transaction à l'issue inconnue ne détruit jamais
 * le fichier d'une pièce jointe enregistrée (décision du 27/12).
 */
@Import(CommitFault.class)
class TrelloImportCommitOutcomeIT extends TrelloImportTestBase {
  private static final String INTERNAL = "Erreur interne du serveur.";

  @AfterEach
  void disarm() {
    CommitFault.reset();
  }

  /** Image avec miniature : deux objets à conserver ou à supprimer. */
  private static Copy image() {
    Copy copy = Copy.of(CARD);
    copy.set("name", "c.png");
    copy.file(T2Images.noisePng(700, 700));
    return copy;
  }

  private Set<String> newObjects(Set<String> before) {
    Set<String> out = new TreeSet<>(storage().keys());
    out.removeAll(before);
    return out;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-060 B1 validée mais réponse perdue : objets, ligne et reçu gardés, le rejeu rend un"
          + " fichier présent")
  void committedReplyLost() {
    Copy copy = image();
    Set<String> before = storage().keys();
    CommitFault.arm(true, false, () -> {});

    Wire.Answer first = copy.send(port);

    assertThat(CommitFault.fired()).as("la panne a eu lieu").isTrue();
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(TrelloImport.receipts(copy.fileId)).isEqualTo(1);
    assertThat(newObjects(before)).as("original et miniature conservés").hasSize(2);
    assertThat(first.status()).as(first.body()).isIn(200, 201);
    String key = first.json().get("key").asString();
    assertThat(storage().exists(key)).isTrue();

    Imported replay = imported(copy.send(port), 200);

    assertThat(replay.key()).isEqualTo(key);
    assertThat(storage().exists(replay.key())).isTrue();
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(newObjects(before)).hasSize(2);
  }

  @Test
  @DisplayName("SC-IMPORT-060 B1 reçu illisible après un COMMIT validé : rien n'est supprimé, 500")
  void committedThenReceiptUnreadable() {
    Copy copy = image();
    Set<String> before = storage().keys();
    CommitFault.arm(true, true, () -> {});

    Wire.Answer first = copy.send(port);

    assertThat(CommitFault.fired()).isTrue();
    assertThat(newObjects(before)).as("rien n'est supprimé").hasSize(2);
    assertThat(first.status()).as(first.body()).isEqualTo(500);
    assertThat(first.json().get("error").asString()).isEqualTo(INTERNAL);
    assertThat(CommitFault.refusedReads()).as("le reçu a été relu").isPositive();

    CommitFault.reset();
    Imported replay = imported(copy.send(port), 200);
    assertThat(storage().exists(replay.key())).isTrue();
    assertThat(T2Data.rows(CARD)).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-060 B1 reçu illisible après une annulation : l'objet orphelin reste, 500, rejouable")
  void rolledBackThenReceiptUnreadable() {
    Copy copy = image();
    Set<String> before = storage().keys();
    CommitFault.arm(false, true, () -> {});

    Wire.Answer first = copy.send(port);

    assertThat(CommitFault.fired()).isTrue();
    assertThat(newObjects(before)).as("dans le doute, rien n'est supprimé").hasSize(2);
    assertThat(first.status()).as(first.body()).isEqualTo(500);
    assertThat(T2Data.rows(CARD)).isEmpty();
    assertThat(CommitFault.refusedReads()).isPositive();

    CommitFault.reset();
    Imported replay = imported(copy.send(port), 201);
    assertThat(storage().exists(replay.key())).isTrue();
  }

  @Test
  @DisplayName("SC-IMPORT-060 B1 transaction vraiment annulée : objets supprimés, 500, rejouable")
  void rolledBack() {
    Copy copy = image();
    Set<String> before = storage().keys();
    CommitFault.arm(false, false, () -> {});

    Wire.Answer first = copy.send(port);

    assertThat(CommitFault.fired()).isTrue();
    assertThat(first.status()).as(first.body()).isEqualTo(500);
    assertThat(T2Data.rows(CARD)).isEmpty();
    assertThat(TrelloImport.receipts(copy.fileId)).isZero();
    assertThat(newObjects(before)).isEmpty();

    Imported replay = imported(copy.send(port), 201);
    assertThat(storage().exists(replay.key())).isTrue();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-060 N1 COMMIT terminé après le début de la relecture du reçu : objets, ligne et reçu"
          + " gardés, le rejeu rend un fichier présent")
  void commitEndsAfterReceiptReread() {
    Copy copy = image();
    Set<String> before = storage().keys();
    CommitFault.armPending(true);

    Wire.Answer first = copy.send(port);

    assertThat(CommitFault.fired()).as("la panne a eu lieu").isTrue();
    CommitFault.completeCommit();
    assertThat(CommitFault.readsDuringCommit())
        .as("le reçu a été relu pendant le COMMIT")
        .isPositive();
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(TrelloImport.receipts(copy.fileId)).isEqualTo(1);
    assertThat(newObjects(before)).as("original et miniature conservés").hasSize(2);
    assertThat(first.status()).as(first.body()).isIn(200, 201);

    Imported replay = imported(copy.send(port), 200);

    assertThat(storage().exists(replay.key())).as("fichier présent").isTrue();
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(newObjects(before)).hasSize(2);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-060 N1 COMMIT toujours en cours à l'expiration de l'attente du verrou : aucun objet"
          + " supprimé, 500, puis le rejeu rend un fichier présent")
  void receiptLockWaitExpires() {
    Copy copy = image();
    Set<String> before = storage().keys();
    CommitFault.armPending(false);

    Wire.Answer first = copy.send(port);

    assertThat(CommitFault.fired()).as("la panne a eu lieu").isTrue();
    assertThat(CommitFault.readsDuringCommit())
        .as("le reçu a été relu pendant le COMMIT")
        .isPositive();
    assertThat(newObjects(before)).as("aucun objet supprimé").hasSize(2);
    assertThat(first.status()).as(first.body()).isEqualTo(500);
    assertThat(first.json().get("error").asString()).isEqualTo(INTERNAL);
    assertThat(CommitFault.rereadError()).as("attente du verrou expirée").isEqualTo(1205);

    CommitFault.completeCommit();
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(TrelloImport.receipts(copy.fileId)).isEqualTo(1);

    Imported replay = imported(copy.send(port), 200);

    assertThat(storage().exists(replay.key())).as("fichier présent").isTrue();
    assertThat(newObjects(before)).hasSize(2);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-058 B1 reçu d'un autre envoi après la panne : objets du perdant supprimés, résultat"
          + " du gagnant")
  void receiptOfAnotherSend() {
    Copy copy = image();
    Set<String> before = storage().keys();
    String winner = "gagnant-" + copy.fileId + ".png";
    CommitFault.arm(
        false,
        false,
        () ->
            AttachmentDatabase.rootExecute(
                List.of(
                    "INSERT INTO attachment.import_file_receipt (file_id, board_id, card_id,"
                        + " trello_id, attachment_id, storage_key, image, created_at) VALUES ("
                        + copy.fileId
                        + ", "
                        + BOARD
                        + ", "
                        + CARD
                        + ", '"
                        + TrelloImport.trelloId(copy.fileId)
                        + "', 424242, '"
                        + winner
                        + "', 1, UTC_TIMESTAMP(6))")));

    Wire.Answer answer = copy.send(port);

    assertThat(CommitFault.fired()).isTrue();
    assertThat(newObjects(before)).as("objets du perdant").isEmpty();
    Imported result = imported(answer, 200);
    assertThat(result).isEqualTo(new Imported(424242, winner, true));
  }
}
