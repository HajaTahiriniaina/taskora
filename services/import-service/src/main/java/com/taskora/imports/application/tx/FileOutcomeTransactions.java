package com.taskora.imports.application.tx;

import com.taskora.imports.application.port.out.FileClaimPort;
import com.taskora.imports.application.port.out.TrelloImportFilePort;
import com.taskora.imports.application.port.out.UnitOfWorkPort;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Écriture finale d'un fichier, seulement si la prise appartient encore à la passe et que la ligne
 * est en attente ; la prise est supprimée dans la même transaction.
 */
public class FileOutcomeTransactions {
  private final UnitOfWorkPort unitOfWork;
  private final FileClaimPort claims;
  private final TrelloImportFilePort files;

  /**
   * Assemble les écritures.
   *
   * @param unitOfWork transaction
   * @param claims prises
   * @param files file
   */
  public FileOutcomeTransactions(
      UnitOfWorkPort unitOfWork, FileClaimPort claims, TrelloImportFilePort files) {
    this.unitOfWork = unitOfWork;
    this.claims = claims;
    this.files = files;
  }

  /**
   * Fichier copié.
   *
   * @param boardId tableau
   * @param fileId fichier
   * @param owner passe
   * @param attachmentId pièce jointe
   * @return faux si rien n'a été écrit
   */
  public boolean done(long boardId, long fileId, String owner, long attachmentId) {
    return owned(fileId, owner, () -> files.markDone(boardId, fileId, attachmentId));
  }

  /**
   * Fichier en échec.
   *
   * @param boardId tableau
   * @param fileId fichier
   * @param owner passe
   * @param error motif
   * @return faux si rien n'a été écrit
   */
  public boolean failed(long boardId, long fileId, String owner, String error) {
    return owned(fileId, owner, () -> files.markFailed(boardId, fileId, error));
  }

  /**
   * Échéance subie : la ligne reste en attente.
   *
   * @param boardId tableau
   * @param fileId fichier
   * @param owner passe
   * @param error compteur
   */
  public void delayed(long boardId, long fileId, String owner, String error) {
    owned(
        fileId,
        owner,
        () -> {
          files.markDelayed(boardId, fileId, error);
          return true;
        });
  }

  /**
   * Page écrite par board-service : les lignes encore tenues quittent la file avec leurs prises.
   *
   * @param boardId tableau
   * @param fileIds fichiers envoyés
   * @param owner passe
   */
  public void abandoned(long boardId, List<Long> fileIds, String owner) {
    unitOfWork.inTransaction(() -> {
      files.deleteAbandoned(boardId, fileIds, owner);
      claims.releaseAll(fileIds, owner);
    });
  }

  private boolean owned(long fileId, String owner, BooleanSupplier write) {
    AtomicBoolean written = new AtomicBoolean();
    unitOfWork.inTransaction(() -> {
      // La suppression verrouille la prise et prouve qu'elle est encore à la passe.
      if (claims.release(fileId, owner)) {
        written.set(write.getAsBoolean());
      }
    });
    return written.get();
  }
}
