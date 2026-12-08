package com.taskora.attachment.adapter.out.storage;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.AsciiFallback;
import com.taskora.attachment.domain.model.ContentDisposition;
import com.taskora.attachment.domain.model.Slugger;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Optional;

/**
 * Stockage local (A-ATT-2 point 4) : {@code <racine>/<clé>}, dossiers créés ({@code rwxrwxr-x}
 * demandé), type par le détecteur, diffusion {@code private, max-age=2592000}.
 */
public final class LocalObjectStorage implements ObjectStoragePort {
  /** {@code LocalFileStorage::respond} : 30 jours, privé. */
  static final String CACHE_CONTROL = "private, max-age=2592000";

  /** {@code mkdir 0775} (le masque du processus s'applique, comme en PHP). */
  private static final FileAttribute<?> DIRECTORY_MODE =
      PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxrwxr-x"));

  private final Path root;
  private final ContentTypeDetectorPort detector;
  private final Slugger slugger;

  /**
   * Crée le stockage.
   *
   * @param root racine ({@code ATTACHMENT_LOCAL_DIR})
   * @param detector détection du type ({@code mime_content_type})
   * @param slugger translittération du nom de repli
   */
  public LocalObjectStorage(Path root, ContentTypeDetectorPort detector, Slugger slugger) {
    this.root = root;
    this.detector = detector;
    this.slugger = slugger;
  }

  /** Fichier d'une clé ; la clé est conforme au motif, la normalisation est un second rempart. */
  private Path pathOf(StorageKey key) {
    Path path = root.resolve(key.value());
    if (!path.normalize().startsWith(root.normalize())) {
      throw new StorageUnavailableException("path", 1, "OutsideRoot", null);
    }
    return path;
  }

  @Override
  public void put(StorageKey key, Path source, String contentType) {
    Path target = pathOf(key);
    try {
      Path parent = target.getParent();
      if (parent != null) {
        createDirectories(parent);
      }
      Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw unavailable("put", e);
    }
  }

  private static void createDirectories(Path dir) throws IOException {
    if (dir.getFileSystem().supportedFileAttributeViews().contains("posix")) {
      Files.createDirectories(dir, DIRECTORY_MODE);
    } else {
      Files.createDirectories(dir);
    }
  }

  @Override
  public boolean exists(StorageKey key) {
    return Files.isRegularFile(pathOf(key));
  }

  @Override
  public Optional<ObjectInfo> info(StorageKey key) {
    Path path = pathOf(key);
    if (!Files.isRegularFile(path)) {
      return Optional.empty();
    }
    try {
      return Optional.of(new ObjectInfo(Files.size(path), detector.detect(path)));
    } catch (NoSuchFileException e) {
      return Optional.empty();
    } catch (IOException e) {
      throw unavailable("info", e);
    }
  }

  @Override
  public void delete(StorageKey key) {
    try {
      Files.deleteIfExists(pathOf(key));
    } catch (IOException e) {
      throw unavailable("delete", e);
    }
  }

  @Override
  public void deleteMany(Collection<StorageKey> keys) {
    for (StorageKey key : new LinkedHashSet<>(keys)) {
      delete(key);
    }
  }

  @Override
  public void download(StorageKey key, Path target) {
    try {
      Files.copy(pathOf(key), target, StandardCopyOption.REPLACE_EXISTING);
    } catch (NoSuchFileException e) {
      throw new ObjectNotFoundException();
    } catch (IOException e) {
      throw unavailable("download", e);
    }
  }

  @Override
  public InputStream openStream(StorageKey key) {
    try {
      return Files.newInputStream(pathOf(key));
    } catch (NoSuchFileException e) {
      throw new ObjectNotFoundException();
    } catch (IOException e) {
      throw unavailable("openStream", e);
    }
  }

  @Override
  public Delivery deliveryFor(StorageKey key, String filename, boolean inline, String contentType) {
    Path path = pathOf(key);
    if (!Files.isRegularFile(path)) {
      throw new ObjectNotFoundException();
    }
    String disposition =
        ContentDisposition.make(
            inline ? "inline" : "attachment", filename, AsciiFallback.of(filename, slugger));
    return new Delivery.LocalFile(path, contentType, disposition, CACHE_CONTROL);
  }

  @Override
  public String describe() {
    return "local:" + root;
  }

  /** Erreur du système de fichiers : opération, une clé et la classe de l'erreur, sans chemin. */
  private static StorageUnavailableException unavailable(String operation, IOException e) {
    return new StorageUnavailableException(operation, 1, e.getClass().getSimpleName(), e);
  }
}
