package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.UploadCardAttachmentUseCase;
import com.taskora.attachment.application.port.in.UploadedFile;
import com.taskora.attachment.application.port.out.ActivityWriterPort;
import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.CardManageQueryPort;
import com.taskora.attachment.application.port.out.OutboxPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.tx.WriteTransactions;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.model.AttachmentAccessPolicy;
import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.AttachmentView;
import com.taskora.attachment.domain.model.PhpJsonEncoder;
import com.taskora.attachment.domain.model.UserSummaryRow;
import java.lang.System.Logger.Level;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Ajout d'une pièce jointe (A-ATT-19 point 2) : accès, fichier, objets, puis une transaction
 * (ligne, activité, événement).
 */
public final class UploadCardAttachmentService implements UploadCardAttachmentUseCase {
  private static final System.Logger LOG =
      System.getLogger(UploadCardAttachmentService.class.getName());

  private final CardManageQueryPort access;
  private final FileIngestion ingestion;
  private final UserDirectoryPort users;
  private final AttachmentWritePort attachments;
  private final ActivityWriterPort activities;
  private final OutboxPort outbox;
  private final WriteTransactions transactions;
  private final Supplier<LocalDateTime> now;
  private final ZoneId zone;

  /**
   * Crée le service.
   *
   * @param access requête d'accès
   * @param ingestion détection, objet et miniature
   * @param users annuaire (auteur de la réponse)
   * @param attachments écritures des pièces jointes
   * @param activities historique
   * @param outbox événements
   * @param transactions transactions d'écriture
   * @param now heure murale du fuseau historique, à la seconde
   * @param zone fuseau historique
   */
  public UploadCardAttachmentService(
      CardManageQueryPort access,
      FileIngestion ingestion,
      UserDirectoryPort users,
      AttachmentWritePort attachments,
      ActivityWriterPort activities,
      OutboxPort outbox,
      WriteTransactions transactions,
      Supplier<LocalDateTime> now,
      ZoneId zone) {
    this.access = access;
    this.ingestion = ingestion;
    this.users = users;
    this.attachments = attachments;
    this.activities = activities;
    this.outbox = outbox;
    this.transactions = transactions;
    this.now = now;
    this.zone = zone;
  }

  @Override
  public AttachmentView upload(long userId, int cardId, Supplier<UploadedFile> file) {
    AttachmentAccessPolicy.check(
        access.findCardAccess(userId, cardId).orElseThrow(ResourceNotFoundException::new));
    UploadedFile received = file.get();
    FileIngestion.StoredFile stored = ingestion.store(received);
    String thumbKey = ingestion.thumbnail(received, stored);
    UserSummaryRow uploader = users.findById(userId).orElse(null);
    LocalDateTime createdAt = now.get();
    String data = PhpJsonEncoder.encode(Map.of("name", stored.name()));
    int id;
    try {
      id =
          transactions.inTransaction(() -> {
            int created =
                attachments.insert(
                    cardId,
                    userId,
                    stored.name(),
                    stored.key(),
                    stored.mime(),
                    stored.size(),
                    thumbKey,
                    createdAt);
            activities.insert(cardId, userId, "attachment", data, createdAt);
            outbox.hold("AttachmentAdded", created, cardId, userId);
            return created;
          });
    } catch (RuntimeException e) {
      // D-ATT-12 = a : les objets déjà écrits restent orphelins, comme dans Symfony.
      LOG.log(Level.WARNING, "orphan objects after rollback, count=" + (thumbKey == null ? 1 : 2));
      throw e;
    }
    return AttachmentView.of(
        new AttachmentRow(
            id,
            cardId,
            userId,
            null,
            stored.name(),
            stored.key(),
            stored.mime(),
            stored.size(),
            thumbKey,
            null,
            createdAt,
            uploader),
        zone);
  }
}
