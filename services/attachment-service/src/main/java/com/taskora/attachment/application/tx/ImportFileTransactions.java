package com.taskora.attachment.application.tx;

import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.ImportCardPort;
import com.taskora.attachment.application.port.out.ImportReceiptPort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.domain.model.ImportTarget;
import com.taskora.attachment.domain.model.TrelloFileLinks;
import java.time.LocalDateTime;
import java.util.List;
import java.util.OptionalInt;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Transaction unique d'une copie (I-ADR-15) : reçu d'abord, pièce jointe, couverture, liens du
 * tableau. Ni historique, ni notification, ni événement.
 */
public final class ImportFileTransactions {
  private static final int PAGE = 500;

  private final UnitOfWorkPort unitOfWork;
  private final ImportReceiptPort receipts;
  private final AttachmentWritePort attachments;
  private final ImportCardPort cards;

  /**
   * Crée la transaction.
   *
   * @param unitOfWork unité de travail
   * @param receipts reçus
   * @param attachments écritures des pièces jointes
   * @param cards cartes et commentaires
   */
  public ImportFileTransactions(
      UnitOfWorkPort unitOfWork,
      ImportReceiptPort receipts,
      AttachmentWritePort attachments,
      ImportCardPort cards) {
    this.unitOfWork = unitOfWork;
    this.receipts = receipts;
    this.attachments = attachments;
    this.cards = cards;
  }

  /**
   * Ligne à écrire.
   *
   * @param name nom brut
   * @param key clé de l'original
   * @param mime type
   * @param size taille
   * @param thumbKey miniature ou nulle
   * @param image image reconnue
   * @param cover couverture à poser
   * @param uploaderId auteur ou nul
   * @param createdAt date Trello
   */
  public record NewRow(
      String name,
      String key,
      String mime,
      long size,
      @Nullable String thumbKey,
      boolean image,
      boolean cover,
      @Nullable Long uploaderId,
      LocalDateTime createdAt) {}

  /**
   * Enregistre la copie.
   *
   * @param target cible
   * @param row ligne
   * @return pièce jointe créée, ou vide si un autre envoi de la même clé a gagné (rien d'écrit)
   */
  public OptionalInt commit(ImportTarget target, NewRow row) {
    return unitOfWork.inTransaction(() -> write(target, row));
  }

  private OptionalInt write(ImportTarget target, NewRow row) {
    if (!receipts.insert(target, row.key(), row.image())) {
      return OptionalInt.empty();
    }
    int id =
        attachments.insert(
            target.cardId(),
            row.uploaderId(),
            row.name(),
            row.key(),
            row.mime(),
            row.size(),
            row.thumbKey(),
            row.createdAt());
    receipts.complete(target.fileId(), id);
    if (row.cover() && row.image()) {
      cards.setCoverIfAbsent(target.cardId(), id);
    }
    rewrite(ImportCardPort.Text.DESCRIPTION, target, "/uploads/" + row.key());
    rewrite(ImportCardPort.Text.COMMENT, target, "/uploads/" + row.key());
    return OptionalInt.of(id);
  }

  /** Un texte à la fois, verrouillé, identifiants croissants lus par pages. */
  private void rewrite(ImportCardPort.Text text, ImportTarget target, String url) {
    int after = 0;
    List<Integer> ids;
    do {
      ids = cards.idsCiting(text, target.boardId(), target.trelloId(), after, PAGE);
      for (int id : ids) {
        String old = cards.lock(text, id);
        if (old != null) {
          String rewritten = TrelloFileLinks.rewrite(old, target.trelloId(), url);
          if (!rewritten.equals(old)) {
            cards.update(text, id, rewritten);
          }
        }
        after = id;
      }
    } while (ids.size() == PAGE);
  }
}
