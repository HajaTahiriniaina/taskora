package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.UploadedFile;
import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.RandomHexPort;
import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.domain.model.ClientFilename;
import com.taskora.attachment.domain.model.DetectedContent;
import com.taskora.attachment.domain.model.ExifOrientation;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.domain.model.MimeRefinement;
import com.taskora.attachment.domain.model.PhpString;
import com.taskora.attachment.domain.model.Slugger;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.domain.model.StorageKeyFactory;
import com.taskora.attachment.domain.model.ThumbnailPlan;
import com.taskora.attachment.domain.model.ThumbnailRule;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Partie commune des deux téléversements ({@code Uploads::storeLocal} et {@code
 * Uploads::thumbnail}) : détection, clé, écriture de l'original, miniature. Toujours appelée hors
 * transaction (R-ATT7). Les journaux ne portent ni nom ni clé.
 */
public final class FileIngestion {
  private static final System.Logger LOG = System.getLogger(FileIngestion.class.getName());
  private static final int MAX_MIME = 120;
  private static final int JPEG = 2;

  private final ContentTypeDetectorPort detector;
  private final ObjectStoragePort storage;
  private final ThumbnailGeneratorPort thumbnails;
  private final RandomHexPort random;
  private final Slugger slugger;
  private final Supplier<YearMonth> month;

  /**
   * Crée l'ingestion.
   *
   * @param detector détection du type
   * @param storage stockage
   * @param thumbnails génération des miniatures
   * @param random partie aléatoire des clés
   * @param slugger translittération
   * @param month mois courant dans le fuseau historique
   */
  public FileIngestion(
      ContentTypeDetectorPort detector,
      ObjectStoragePort storage,
      ThumbnailGeneratorPort thumbnails,
      RandomHexPort random,
      Slugger slugger,
      Supplier<YearMonth> month) {
    this.detector = detector;
    this.storage = storage;
    this.thumbnails = thumbnails;
    this.random = random;
    this.slugger = slugger;
    this.month = month;
  }

  /**
   * Fichier stocké.
   *
   * @param key clé de l'original
   * @param name nom affiché
   * @param mime type retenu (affiné, 120 points de code au plus)
   * @param size taille
   * @param image type image et en-tête valide
   * @param dimensions dimensions de l'en-tête, nulles si illisibles
   */
  record StoredFile(
      String key,
      String name,
      String mime,
      long size,
      boolean image,
      @Nullable ImageDimensions dimensions) {}

  /** Détecte le type, calcule la clé et écrit l'original. */
  StoredFile store(UploadedFile file) {
    String detected = detector.detect(file.path());
    Optional<ImageDimensions> dimensions = probe(file.path());
    StorageKeyFactory.NewObject object =
        StorageKeyFactory.create(
            ClientFilename.of(file.clientName()),
            DetectedContent.of(detected, dimensions),
            random.next(),
            month.get(),
            slugger);
    String mime = PhpString.mbSubstr(MimeRefinement.refine(detected, object.ext()), 0, MAX_MIME);
    storage.put(StorageKey.of(object.key()), file.path(), mime);
    return new StoredFile(
        object.key(), object.name(), mime, file.size(), object.image(), dimensions.orElse(null));
  }

  /** Produit et écrit la miniature ; tout échec donne une valeur nulle (parité). */
  @Nullable String thumbnail(UploadedFile file, StoredFile stored) {
    ImageDimensions dimensions = stored.dimensions();
    if (!stored.image() || dimensions == null) {
      return null;
    }
    return thumbnail(file.path(), stored.size(), dimensions);
  }

  /**
   * Miniature d'une image locale, écrite sous une nouvelle clé (envois de T2).
   *
   * @param source image locale
   * @param size taille du fichier
   * @param dimensions dimensions de l'en-tête
   * @return clé écrite, ou nulle
   */
  @Nullable String thumbnail(Path source, long size, ImageDimensions dimensions) {
    return thumbnail(source, size, dimensions, plan -> thumbnails.generate(source, plan));
  }

  /**
   * Comme {@link #thumbnail(Path, long, ImageDimensions)}, à la demande (T4) : l'attente d'un
   * décodeur est bornée (A-ATT-27 point 3).
   *
   * @param source image locale
   * @param size taille du fichier
   * @param dimensions dimensions de l'en-tête
   * @param decoderWait attente maximale d'un décodeur
   * @return clé écrite, ou nulle
   */
  @Nullable String thumbnail(
      Path source, long size, ImageDimensions dimensions, Duration decoderWait) {
    return thumbnail(
        source, size, dimensions, plan -> thumbnails.generate(source, plan, decoderWait));
  }

  private @Nullable String thumbnail(
      Path source,
      long size,
      ImageDimensions dimensions,
      Function<ThumbnailPlan, Optional<Path>> generate) {
    Optional<ThumbnailPlan> plan =
        ThumbnailRule.plan(dimensions, size, orientation(source, dimensions));
    if (plan.isEmpty()) {
      return null;
    }
    Optional<Path> webp = generate.apply(plan.get());
    if (webp.isEmpty()) {
      return null;
    }
    try {
      YearMonth now = month.get();
      StorageKey key =
          StorageKey.of(
              String.format(
                  "%04d/%02d/%s/thumb.webp", now.getYear(), now.getMonthValue(), random.next()));
      storage.put(key, webp.get(), "image/webp");
      return key.value();
    } catch (RuntimeException e) {
      LOG.log(Level.WARNING, "thumbnail not stored, class=" + e.getClass().getName());
      return null;
    } finally {
      try {
        Files.deleteIfExists(webp.get());
      } catch (IOException e) {
        LOG.log(Level.WARNING, "temporary file not deleted, count=1");
      }
    }
  }

  static Optional<ImageDimensions> probe(Path path) {
    try (InputStream in = new BufferedInputStream(Files.newInputStream(path))) {
      return ImageHeaderProbe.probe(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static int orientation(Path path, ImageDimensions dimensions) {
    if (dimensions.imageType() != JPEG) {
      return 1;
    }
    try (InputStream in = new BufferedInputStream(Files.newInputStream(path))) {
      return ExifOrientation.read(in);
    } catch (IOException e) {
      return 1;
    }
  }
}
