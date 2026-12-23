package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.ReleaseStorageKeysUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageReleaseReceiptPort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.application.tx.ReleaseReceiptTransactions;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.StorageKey;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Libération (T4, A-ATT-26) : reçu lu, suppression hors transaction, reçu écrit après. Une
 * suppression en échec ne laisse aucun reçu : le rejeu supprime de nouveau.
 */
public final class ReleaseStorageKeysService implements ReleaseStorageKeysUseCase {
  private static final System.Logger LOG =
      System.getLogger(ReleaseStorageKeysService.class.getName());

  private final StorageReleaseReceiptPort receipts;
  private final ObjectStoragePort storage;
  private final ReleaseReceiptTransactions transactions;

  /**
   * Crée le service.
   *
   * @param receipts reçus
   * @param storage stockage
   * @param unitOfWork unité de travail (ouverte depuis {@code application.tx} seulement)
   */
  public ReleaseStorageKeysService(
      StorageReleaseReceiptPort receipts, ObjectStoragePort storage, UnitOfWorkPort unitOfWork) {
    this.receipts = receipts;
    this.storage = storage;
    this.transactions = new ReleaseReceiptTransactions(unitOfWork, receipts);
  }

  @Override
  public ReleaseResult release(String eventId, List<String> keys) {
    if (receipts.isRecorded(eventId)) {
      return new ReleaseResult(0, 0);
    }
    List<StorageKey> conforming = new ArrayList<>();
    int skipped = 0;
    for (String key : new LinkedHashSet<>(keys)) {
      if (KeyPattern.matches(key)) {
        conforming.add(StorageKey.of(key));
      } else {
        skipped++;
      }
    }
    if (skipped > 0) {
      LOG.log(Level.WARNING, "release skippedKeyCount={0}", skipped);
    }
    if (!conforming.isEmpty()) {
      storage.deleteMany(conforming);
    }
    transactions.record(eventId);
    return new ReleaseResult(conforming.size(), skipped);
  }
}
