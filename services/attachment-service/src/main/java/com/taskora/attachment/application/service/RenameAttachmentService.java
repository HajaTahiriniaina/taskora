package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.RenameAttachmentUseCase;
import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.CardManageQueryPort;
import com.taskora.attachment.application.tx.WriteTransactions;
import com.taskora.attachment.domain.exception.ForbiddenOperationException;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.model.AttachmentAccessPolicy;
import com.taskora.attachment.domain.model.AttachmentManagePolicy;
import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.AttachmentView;
import com.taskora.attachment.domain.model.CorrectedRenameRule;
import com.taskora.attachment.domain.model.ManagedAttachment;
import com.taskora.attachment.domain.model.RenameResult;
import java.time.ZoneId;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Renommage (A-ATT-19 point 4) : accès, garde E3, corps, puis {@code UPDATE} en transaction. */
public final class RenameAttachmentService implements RenameAttachmentUseCase {
  private final CardManageQueryPort access;
  private final AttachmentWritePort attachments;
  private final WriteTransactions transactions;
  private final ZoneId zone;

  /**
   * Crée le service.
   *
   * @param access requête d'accès
   * @param attachments écritures des pièces jointes
   * @param transactions transactions d'écriture
   * @param zone fuseau historique
   */
  public RenameAttachmentService(
      CardManageQueryPort access,
      AttachmentWritePort attachments,
      WriteTransactions transactions,
      ZoneId zone) {
    this.access = access;
    this.attachments = attachments;
    this.transactions = transactions;
    this.zone = zone;
  }

  @Override
  public AttachmentView rename(long userId, int attachmentId, Supplier<@Nullable Object> rawName) {
    ManagedAttachment found =
        access.findAttachment(userId, attachmentId).orElseThrow(ResourceNotFoundException::new);
    AttachmentAccessPolicy.check(found.access());
    AttachmentRow row = found.row();
    if (!AttachmentManagePolicy.canManage(row.uploaderId(), userId, found.access().role())) {
      throw new ForbiddenOperationException();
    }
    String name =
        switch (CorrectedRenameRule.apply(row.name(), rawName.get())) {
          case RenameResult.Renamed renamed -> renamed.name();
          case RenameResult.Rejected rejected ->
              throw new InvalidRequestException(rejected.message());
        };
    transactions.inTransaction(() -> {
      if (attachments.updateName(attachmentId, name) == 0) {
        throw new ResourceNotFoundException();
      }
      return name;
    });
    return AttachmentView.of(
        new AttachmentRow(
            row.id(),
            row.cardId(),
            row.uploaderId(),
            row.commentId(),
            name,
            row.storageKey(),
            row.mimeType(),
            row.size(),
            row.thumbKey(),
            row.previewKey(),
            row.createdAt(),
            row.uploader()),
        zone);
  }
}
