package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.EnsureThumbnailUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.ObjectStream;
import com.taskora.attachment.application.port.out.ThumbnailCandidateQueryPort;
import com.taskora.attachment.application.port.out.ThumbnailCandidateQueryPort.Candidate;
import com.taskora.attachment.application.port.out.ThumbnailKeyWritePort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import com.taskora.attachment.application.tx.ThumbnailKeyTransactions;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.domain.model.TemporaryFileLayout;
import com.taskora.attachment.domain.model.ThumbnailRule;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Miniature à la demande ({@code Uploads::thumbnailFor}, A-ATT-26 point 6) : ligne, miniature
 * connue, place, en-tête lu en flux, original en fichier temporaire, miniature de T2, puis mise à
 * jour conditionnelle de {@code thumb_key}. Le stockage et le décodage ne sont appelés que hors
 * transaction. Les journaux ne portent ni nom ni clé.
 */
public final class EnsureThumbnailService implements EnsureThumbnailUseCase {
  private static final System.Logger LOG = System.getLogger(EnsureThumbnailService.class.getName());

  /** {@code Attachment::isImage} : l'extension de la clé, sensible à la casse. */
  private static final Pattern IMAGE_KEY =
      Pattern.compile("\\.(png|jpg|gif|webp)$", Pattern.UNIX_LINES);

  /** Type d'en-tête ({@code IMAGETYPE_*}) attendu pour chaque type enregistré décodable. */
  private static final Map<String, Integer> DECODABLE =
      Map.of("image/gif", 1, "image/jpeg", 2, "image/png", 3, "image/webp", 18);

  private final ThumbnailCandidateQueryPort candidates;
  private final ObjectStoragePort storage;
  private final FileIngestion ingestion;
  private final ThumbnailKeyTransactions transactions;
  private final Semaphore slots;
  private final Duration wait;

  /**
   * Crée le service.
   *
   * @param candidates lecture de la ligne
   * @param thumbKeys mise à jour conditionnelle
   * @param storage stockage
   * @param ingestion miniature de T2
   * @param unitOfWork unité de travail (ouverte depuis {@code application.tx} seulement)
   * @param concurrency places (2)
   * @param wait budget d'attente de l'appel : place, lectures et décodeur (3 s)
   */
  public EnsureThumbnailService(
      ThumbnailCandidateQueryPort candidates,
      ThumbnailKeyWritePort thumbKeys,
      ObjectStoragePort storage,
      FileIngestion ingestion,
      UnitOfWorkPort unitOfWork,
      int concurrency,
      Duration wait) {
    this.candidates = candidates;
    this.storage = storage;
    this.ingestion = ingestion;
    this.transactions = new ThumbnailKeyTransactions(unitOfWork, thumbKeys);
    this.slots = new Semaphore(concurrency, true);
    this.wait = wait;
  }

  @Override
  public Optional<String> ensure(int attachmentId) {
    Candidate candidate =
        candidates.findForThumbnail(attachmentId).orElseThrow(ResourceNotFoundException::new);
    String known = candidate.thumbKey();
    if (isKnown(known) || !IMAGE_KEY.matcher(candidate.storageKey()).find()) {
      return Optional.ofNullable(known);
    }
    Integer imageType = DECODABLE.get(candidate.mimeType());
    if (imageType == null || !KeyPattern.matches(candidate.storageKey())) {
      return Optional.empty();
    }
    String written = produce(StorageKey.of(candidate.storageKey()), imageType);
    return written == null ? Optional.empty() : Optional.of(retain(attachmentId, written));
  }

  /** PHP tient {@code null}, {@code ''} et {@code '0'} pour faux. */
  private static boolean isKnown(@Nullable String thumbKey) {
    return thumbKey != null && !thumbKey.isEmpty() && !"0".equals(thumbKey);
  }

  /**
   * Produit et écrit la miniature, sous une place rendue sur tous les chemins ; aucune place, un
   * budget d'attente épuisé avant le téléchargement, ou tout échec du stockage ou du décodage,
   * donne une valeur nulle (parité, DV-29). Épuisé après le téléchargement, l'original n'est décodé
   * que si un décodeur est libre tout de suite, sans attente. Le budget est contrôlé entre les
   * étapes : ni un transfert ni un décodage commencés ne sont interrompus (A-ATT-27).
   */
  private @Nullable String produce(StorageKey original, int imageType) {
    long deadline = System.nanoTime() + wait.toNanos();
    if (!takeSlot(deadline)) {
      return null;
    }
    try {
      if (!thumbnailPossible(original, imageType) || left(deadline).isZero()) {
        return null;
      }
      Path copy = createTemporaryFile();
      try {
        storage.download(original, copy);
        // Le décodage suit le type de la ligne, comme imagecreatefrompng et ses voisines.
        Optional<ImageDimensions> dimensions =
            FileIngestion.probe(copy).filter(d -> d.imageType() == imageType);
        return dimensions.isEmpty()
            ? null
            : ingestion.thumbnail(copy, Files.size(copy), dimensions.get(), left(deadline));
      } finally {
        deleteTemporaryFile(copy);
      }
    } catch (IOException | RuntimeException e) {
      LOG.log(Level.WARNING, "thumbnail not generated, class=" + e.getClass().getName());
      return null;
    } finally {
      slots.release();
    }
  }

  /**
   * Lit le seul en-tête en flux : même type que la ligne et plan de miniature possible. Le flux est
   * abandonné, jamais vidangé ni fermé avant : en S3, {@code close} peut lire tout l'objet.
   */
  private boolean thumbnailPossible(StorageKey original, int imageType) throws IOException {
    ObjectStream object = storage.read(original);
    try {
      return ImageHeaderProbe.probe(new BufferedInputStream(object.body()))
          .filter(d -> d.imageType() == imageType)
          .flatMap(d -> ThumbnailRule.plan(d, object.size(), 1))
          .isPresent();
    } finally {
      object.abort();
    }
  }

  /** Reste du budget, nul une fois l'échéance atteinte (comparaison par différence). */
  private static Duration left(long deadline) {
    return Duration.ofNanos(Math.max(0L, deadline - System.nanoTime()));
  }

  private boolean takeSlot(long deadline) {
    try {
      return slots.tryAcquire(left(deadline).toNanos(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /** DV-28 : la première clé écrite gagne ; sinon la miniature produite est retirée. */
  private String retain(int attachmentId, String written) {
    boolean claimed;
    try {
      claimed = transactions.claim(attachmentId, written);
    } catch (RuntimeException e) {
      // Issue de la validation inconnue : l'objet n'est pas supprimé.
      LOG.log(Level.WARNING, "thumbnail update failed, orphan object keyCount=1");
      throw e;
    }
    if (claimed) {
      return written;
    }
    @Nullable String winner = null;
    try {
      winner =
          candidates
              .findForThumbnail(attachmentId)
              .orElseThrow(ResourceNotFoundException::new)
              .thumbKey();
    } finally {
      discard(written);
    }
    if (winner == null || !isKnown(winner)) {
      throw new IllegalStateException("thumb_key neither claimed nor set");
    }
    return winner;
  }

  private void discard(String key) {
    try {
      storage.deleteMany(List.of(StorageKey.of(key)));
    } catch (RuntimeException e) {
      LOG.log(Level.WARNING, "thumbnail object not deleted, keyCount=1");
    }
  }

  /** Préfixe des miniatures : le fichier est couvert par la purge des orphelins au démarrage. */
  private static Path createTemporaryFile() {
    try {
      Path directory =
          Files.createDirectories(
              Path.of(System.getProperty("java.io.tmpdir"), TemporaryFileLayout.DIRECTORY),
              PosixFilePermissions.asFileAttribute(
                  PosixFilePermissions.fromString(TemporaryFileLayout.DIRECTORY_PERMISSIONS)));
      return Files.createTempFile(
          directory,
          TemporaryFileLayout.THUMBNAIL_PREFIX,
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
