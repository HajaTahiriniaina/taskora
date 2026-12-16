package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.DeleteAttachmentUseCase;
import com.taskora.attachment.application.port.out.ActivityWriterPort;
import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.CardManageQueryPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.OutboxPort;
import com.taskora.attachment.application.tx.WriteTransactions;
import com.taskora.attachment.domain.exception.ForbiddenOperationException;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.model.AttachmentAccessPolicy;
import com.taskora.attachment.domain.model.AttachmentManagePolicy;
import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.ManagedAttachment;
import com.taskora.attachment.domain.model.PhpJsonEncoder;
import com.taskora.attachment.domain.model.StorageKey;
import java.lang.System.Logger.Level;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Suppression (A-ATT-19 point 3) : accès, garde E3, transaction (activité, ligne, événement), puis
 * suppression des objets après validation.
 */
public final class DeleteAttachmentService implements DeleteAttachmentUseCase {
  private static final System.Logger LOG =
      System.getLogger(DeleteAttachmentService.class.getName());

  private final CardManageQueryPort access;
  private final ObjectStoragePort storage;
  private final AttachmentWritePort attachments;
  private final ActivityWriterPort activities;
  private final OutboxPort outbox;
  private final WriteTransactions transactions;
  private final Supplier<LocalDateTime> now;

  /**
   * Crée le service.
   *
   * @param access requête d'accès
   * @param storage stockage
   * @param attachments écritures des pièces jointes
   * @param activities historique
   * @param outbox événements
   * @param transactions transactions d'écriture
   * @param now heure murale du fuseau historique, à la seconde
   */
  public DeleteAttachmentService(
      CardManageQueryPort access,
      ObjectStoragePort storage,
      AttachmentWritePort attachments,
      ActivityWriterPort activities,
      OutboxPort outbox,
      WriteTransactions transactions,
      Supplier<LocalDateTime> now) {
    this.access = access;
    this.storage = storage;
    this.attachments = attachments;
    this.activities = activities;
    this.outbox = outbox;
    this.transactions = transactions;
    this.now = now;
  }

  @Override
  public void delete(long userId, int attachmentId) {
    ManagedAttachment found =
        access.findAttachment(userId, attachmentId).orElseThrow(ResourceNotFoundException::new);
    AttachmentAccessPolicy.check(found.access());
    AttachmentRow row = found.row();
    if (!AttachmentManagePolicy.canManage(row.uploaderId(), userId, found.access().role())) {
      throw new ForbiddenOperationException();
    }
    int cardId = Math.toIntExact(row.cardId());
    String data = PhpJsonEncoder.encode(Map.of("name", row.name()));
    LocalDateTime createdAt = now.get();
    transactions.inTransaction(() -> {
      activities.insert(cardId, userId, "attachment_removed", data, createdAt);
      if (attachments.delete(attachmentId) == 0) {
        throw new ResourceNotFoundException();
      }
      outbox.hold("AttachmentRemoved", attachmentId, cardId, userId);
      return attachmentId;
    });
    deleteObjects(row);
  }

  private void deleteObjects(AttachmentRow row) {
    Set<StorageKey> keys = new LinkedHashSet<>();
    int skipped = add(keys, row.thumbKey()) + add(keys, row.previewKey());
    if (row.commentId() == null) {
      skipped += add(keys, row.storageKey());
    }
    if (skipped > 0) {
      LOG.log(Level.WARNING, "malformed object keys skipped, keyCount=" + skipped);
    }
    if (keys.isEmpty()) {
      return;
    }
    try {
      storage.deleteMany(keys);
    } catch (RuntimeException e) {
      LOG.log(Level.WARNING, "objects not deleted, keyCount=" + keys.size());
    }
  }

  /** Ajoute la clé si elle suit le motif ; rend 1 pour une clé présente mais hors motif. */
  private static int add(Set<StorageKey> keys, @Nullable String value) {
    // Une valeur hors motif (dont nulle, vide ou « 0 ») n'atteint jamais le stockage.
    if (value == null || value.isEmpty() || "0".equals(value)) {
      return 0;
    }
    if (!KeyPattern.matches(value)) {
      return 1;
    }
    keys.add(StorageKey.of(value));
    return 0;
  }
}
