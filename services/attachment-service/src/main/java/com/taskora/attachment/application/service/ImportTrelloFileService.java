package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.ImportTrelloFileUseCase;
import com.taskora.attachment.application.port.in.UploadedFile;
import com.taskora.attachment.application.port.out.ImportCardPort;
import com.taskora.attachment.application.port.out.ImportReceiptPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.tx.ImportFileTransactions;
import com.taskora.attachment.domain.exception.ImportKeyConflictException;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import com.taskora.attachment.domain.model.ImportTarget;
import com.taskora.attachment.domain.model.ImportedFile;
import com.taskora.attachment.domain.model.StorageKey;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Copie idempotente d'un fichier Trello : objets hors transaction, puis une transaction. Les objets
 * d'une copie non enregistrée sont supprimés (I-ADR-15 point 4).
 */
public final class ImportTrelloFileService implements ImportTrelloFileUseCase {
  private static final System.Logger LOG =
      System.getLogger(ImportTrelloFileService.class.getName());

  private final ImportReceiptPort receipts;
  private final ImportCardPort cards;
  private final UserDirectoryPort users;
  private final FileIngestion ingestion;
  private final ObjectStoragePort storage;
  private final ImportFileTransactions transactions;

  /**
   * Crée le service.
   *
   * @param receipts reçus
   * @param cards cartes
   * @param users annuaire
   * @param ingestion détection, objet et miniature
   * @param storage stockage
   * @param transactions transaction de la copie
   */
  public ImportTrelloFileService(
      ImportReceiptPort receipts,
      ImportCardPort cards,
      UserDirectoryPort users,
      FileIngestion ingestion,
      ObjectStoragePort storage,
      ImportFileTransactions transactions) {
    this.receipts = receipts;
    this.cards = cards;
    this.users = users;
    this.ingestion = ingestion;
    this.storage = storage;
    this.transactions = transactions;
  }

  @Override
  public Optional<ImportedFile> replay(ImportTarget target) {
    Optional<ImportReceiptPort.Receipt> receipt = receipts.find(target.fileId());
    if (receipt.isPresent() && !receipt.get().target().equals(target)) {
      throw new ImportKeyConflictException();
    }
    return receipt.map(ImportReceiptPort.Receipt::file);
  }

  @Override
  public void check(ImportTarget target, @Nullable Long uploaderId) {
    if (!cards.cardBelongsTo(target.cardId(), target.boardId())) {
      throw new InvalidRequestException("Le champ \"cardId\" est invalide.");
    }
    if (uploaderId != null && users.findById(uploaderId).isEmpty()) {
      throw new InvalidRequestException("Le champ \"uploaderId\" est invalide.");
    }
  }

  @Override
  public Result importFile(ImportTarget target, NewFile file) {
    // La clé se construit sur le nom brut sans « / » ni « \ » : pas de réduction en nom de base.
    UploadedFile content =
        new UploadedFile(
            file.name().replace("/", "").replace("\\", ""),
            file.content().path(),
            file.content().size());
    FileIngestion.StoredFile stored = ingestion.store(content);
    List<StorageKey> objects = new ArrayList<>();
    objects.add(StorageKey.of(stored.key()));
    OptionalInt id;
    try {
      String thumbKey = ingestion.thumbnail(content, stored);
      if (thumbKey != null) {
        objects.add(StorageKey.of(thumbKey));
      }
      id =
          transactions.commit(
              target,
              new ImportFileTransactions.NewRow(
                  file.name(),
                  stored.key(),
                  stored.mime(),
                  stored.size(),
                  thumbKey,
                  stored.image(),
                  file.cover(),
                  file.uploaderId(),
                  file.date()));
    } catch (RuntimeException | Error failure) {
      Optional<Result> settled = settle(target, stored.key(), objects, failure);
      if (settled.isPresent()) {
        return settled.get();
      }
      throw failure;
    }
    if (id.isPresent()) {
      return new Result(new ImportedFile(id.getAsInt(), stored.key(), stored.image()), true);
    }
    return settle(target, stored.key(), objects, null).orElseThrow(IllegalStateException::new);
  }

  /**
   * Copie non confirmée : le reçu est relu avant toute suppression, car le serveur a pu valider
   * sans que la réponse arrive, ou valider encore : la relecture est verrouillante. Relecture
   * impossible : rien n'est supprimé, un objet orphelin vaut mieux qu'un fichier perdu.
   *
   * @return résultat enregistré (le nôtre ou celui d'un autre envoi), vide si rien ne l'est
   */
  private Optional<Result> settle(
      ImportTarget target, String key, List<StorageKey> objects, @Nullable Throwable failure) {
    Optional<ImportReceiptPort.Receipt> receipt;
    try {
      receipt = receipts.findLocked(target.fileId());
    } catch (RuntimeException unreadable) {
      LOG.log(Level.WARNING, "receipt unreadable, objects kept, count=" + objects.size());
      if (failure == null) {
        throw unreadable;
      }
      return Optional.empty();
    }
    if (receipt.isPresent() && receipt.get().file().key().equals(key)) {
      return Optional.of(new Result(receipt.get().file(), true));
    }
    delete(objects);
    return receipt.isEmpty()
        ? Optional.empty()
        : replay(target).map(winner -> new Result(winner, false));
  }

  private void delete(List<StorageKey> objects) {
    try {
      storage.deleteMany(objects);
    } catch (RuntimeException e) {
      LOG.log(Level.WARNING, "orphan objects, count=" + objects.size());
    }
  }
}
