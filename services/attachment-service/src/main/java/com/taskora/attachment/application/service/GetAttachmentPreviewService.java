package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.GetAttachmentPreviewUseCase;
import com.taskora.attachment.application.port.out.AttachmentPreviewQueryPort;
import com.taskora.attachment.application.port.out.DocumentConverterPort;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.ObjectStream;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.application.tx.PreviewKeyTransactions;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.exception.UnsupportedPreviewTypeException;
import com.taskora.attachment.domain.model.AttachmentAccessPolicy;
import com.taskora.attachment.domain.model.AttachmentNaming;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.OfficePreview;
import com.taskora.attachment.domain.model.PreviewCandidate;
import com.taskora.attachment.domain.model.PreviewKeyFactory;
import com.taskora.attachment.domain.model.PreviewKeyRule;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.domain.model.TemporaryFileLayout;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Aperçu PDF (A-ATT-23) : accès, aperçu connu, type, place de conversion, original en fichier
 * temporaire, conversion, écriture du PDF, puis mise à jour conditionnelle de {@code preview_key}.
 * Le stockage et le convertisseur ne sont appelés que hors transaction. Les journaux ne portent ni
 * nom ni clé.
 */
public final class GetAttachmentPreviewService implements GetAttachmentPreviewUseCase {
  private static final System.Logger LOG =
      System.getLogger(GetAttachmentPreviewService.class.getName());
  private static final String PDF_TYPE = "application/pdf";

  private final AttachmentPreviewQueryPort query;
  private final ObjectStoragePort storage;
  private final DocumentConverterPort converter;
  private final RandomHexPort random;
  private final Supplier<YearMonth> month;
  private final PreviewKeyTransactions transactions;
  private final Semaphore slots;
  private final Duration slotWait;

  /**
   * Crée le service.
   *
   * @param query lecture de la pièce jointe
   * @param storage stockage
   * @param converter conversion en PDF
   * @param random partie aléatoire des clés
   * @param month mois courant dans le fuseau historique
   * @param transactions mise à jour de {@code preview_key}
   * @param concurrency conversions simultanées au plus
   * @param slotWait attente maximale d'une place
   */
  public GetAttachmentPreviewService(
      AttachmentPreviewQueryPort query,
      ObjectStoragePort storage,
      DocumentConverterPort converter,
      RandomHexPort random,
      Supplier<YearMonth> month,
      PreviewKeyTransactions transactions,
      int concurrency,
      Duration slotWait) {
    this.query = query;
    this.storage = storage;
    this.converter = converter;
    this.random = random;
    this.month = month;
    this.transactions = transactions;
    this.slots = new Semaphore(concurrency, true);
    this.slotWait = slotWait;
  }

  @Override
  public String preview(long userId, int attachmentId) {
    PreviewCandidate candidate =
        query.findForPreview(userId, attachmentId).orElseThrow(ResourceNotFoundException::new);
    AttachmentAccessPolicy.check(candidate.access());
    String known = candidate.previewKey();
    if (known != null && PreviewKeyRule.isKnown(known)) {
      return known;
    }
    String storageKey = candidate.access().storageKey();
    String extension = AttachmentNaming.extension(candidate.name(), storageKey);
    if (!OfficePreview.supports(extension)) {
      throw new UnsupportedPreviewTypeException();
    }
    StorageKey written = produce(storageKey, extension);
    return retain(userId, attachmentId, written);
  }

  /** Convertit et écrit le PDF, sous une place de conversion rendue sur tous les chemins. */
  private StorageKey produce(String storageKey, String extension) {
    takeSlot();
    try {
      // DV-24 : une clé hors motif n'est jamais lue.
      if (!KeyPattern.matches(storageKey)) {
        throw new ResourceNotFoundException();
      }
      Path original = createTemporaryFile();
      try {
        fetch(StorageKey.of(storageKey), original);
        Path pdf = createTemporaryFile();
        try {
          converter.convert(original, extension, pdf);
          StorageKey key = PreviewKeyFactory.create(random.next(), month.get());
          storage.put(key, pdf, PDF_TYPE);
          return key;
        } finally {
          deleteTemporaryFile(pdf);
        }
      } finally {
        deleteTemporaryFile(original);
      }
    } finally {
      slots.release();
    }
  }

  private void takeSlot() {
    boolean taken = false;
    try {
      taken = slots.tryAcquire(slotWait.toNanos(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    if (!taken) {
      throw new SlotUnavailableException();
    }
  }

  private void fetch(StorageKey key, Path target) {
    ObjectStream source;
    try {
      source = storage.read(key);
    } catch (ObjectNotFoundException e) {
      throw new ResourceNotFoundException();
    }
    boolean complete = false;
    try (source) {
      try {
        InputStream body = source.body();
        Files.copy(body, target, StandardCopyOption.REPLACE_EXISTING);
        complete = true;
      } finally {
        if (!complete) {
          source.abort();
        }
      }
    } catch (IOException e) {
      throw new StorageUnavailableException("read", 1, e.getClass().getSimpleName(), e);
    }
  }

  /** DV-25 : la première clé écrite gagne ; sinon le PDF produit est retiré du stockage. */
  private String retain(long userId, int attachmentId, StorageKey written) {
    boolean claimed;
    try {
      claimed = transactions.claim(attachmentId, written.value());
    } catch (RuntimeException e) {
      // Issue de la validation inconnue : l'objet n'est pas supprimé.
      LOG.log(Level.WARNING, "preview update failed, orphan object keyCount=1");
      throw e;
    }
    if (claimed) {
      return written.value();
    }
    @Nullable String winner = null;
    try {
      Optional<PreviewCandidate> current = query.findForPreview(userId, attachmentId);
      if (current.isEmpty()) {
        throw new ResourceNotFoundException();
      }
      winner = current.get().previewKey();
    } finally {
      discard(written);
    }
    if (winner == null || !PreviewKeyRule.isKnown(winner)) {
      throw new IllegalStateException("preview_key neither claimed nor set");
    }
    return winner;
  }

  private void discard(StorageKey key) {
    try {
      storage.deleteMany(List.of(key));
    } catch (RuntimeException e) {
      LOG.log(Level.WARNING, "preview object not deleted, keyCount=1");
    }
  }

  private static Path createTemporaryFile() {
    try {
      Path directory =
          Files.createDirectories(
              Path.of(System.getProperty("java.io.tmpdir"), TemporaryFileLayout.DIRECTORY),
              PosixFilePermissions.asFileAttribute(
                  PosixFilePermissions.fromString(TemporaryFileLayout.DIRECTORY_PERMISSIONS)));
      return Files.createTempFile(
          directory,
          TemporaryFileLayout.PREVIEW_PREFIX,
          "",
          PosixFilePermissions.asFileAttribute(
              PosixFilePermissions.fromString(TemporaryFileLayout.FILE_PERMISSIONS)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void deleteTemporaryFile(Path file) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      LOG.log(Level.WARNING, "temporary file not deleted, count=1");
    }
  }
}
