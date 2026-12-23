package com.taskora.attachment.application.tx;

import com.taskora.attachment.application.port.out.StorageReleaseReceiptPort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;

/** Transaction courte du reçu de {@code release}, ouverte après la suppression (T4). */
public final class ReleaseReceiptTransactions {
  private final UnitOfWorkPort unitOfWork;
  private final StorageReleaseReceiptPort receipts;

  /**
   * Crée les transactions.
   *
   * @param unitOfWork unité de travail
   * @param receipts reçus
   */
  public ReleaseReceiptTransactions(UnitOfWorkPort unitOfWork, StorageReleaseReceiptPort receipts) {
    this.unitOfWork = unitOfWork;
    this.receipts = receipts;
  }

  /**
   * Écrit le reçu ; une livraison concurrente qui l'a déjà écrit n'est pas une erreur.
   *
   * @param eventId UUID en minuscules
   */
  public void record(String eventId) {
    unitOfWork.inTransaction(() -> receipts.insertIfAbsent(eventId));
  }
}
