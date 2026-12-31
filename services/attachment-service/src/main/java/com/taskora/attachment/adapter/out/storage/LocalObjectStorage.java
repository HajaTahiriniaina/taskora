package com.taskora.attachment.adapter.out.storage;

import com.taskora.attachment.application.port.out.ContentTypeDetectorPort;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.ObjectStream;
import com.taskora.attachment.application.port.out.StorageContainerMissingException;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.application.port.out.StoredObject;
import com.taskora.attachment.domain.model.AsciiFallback;
import com.taskora.attachment.domain.model.ContentDisposition;
import com.taskora.attachment.domain.model.MimeRefinement;
import com.taskora.attachment.domain.model.Slugger;
import com.taskora.attachment.domain.model.StorageKey;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileSystemException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Stockage local (A-ATT-2 point 4) : {@code <racine>/<clé>}, dossiers créés ({@code rwxrwxr-x}
 * demandé), fichiers créés au mode ordinaire (0666 filtré par l'umask ou l'ACL du dossier), type
 * par le détecteur, diffusion {@code private, max-age=2592000}.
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
      // Création ordinaire comme file_put_contents : 0666 filtré par l'umask du processus ou par
      // l'ACL par défaut du dossier. Pas de Files.copy (il reprend le mode de la source, souvent
      // 0600) ni de chmod : SC-ATTACH-051 reste satisfait sous umask 022 sans ACL (0644), et le
      // retour arrière vers Symfony peut réécrire et supprimer selon l'ACL du dossier.
      try (OutputStream out =
          Files.newOutputStream(
              target,
              StandardOpenOption.CREATE,
              StandardOpenOption.TRUNCATE_EXISTING,
              StandardOpenOption.WRITE,
              LinkOption.NOFOLLOW_LINKS)) {
        Files.copy(source, out);
      }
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
    Optional<Path> real = realFile(key);
    if (real.isEmpty()) {
      // Racine disparue ou qui n'est pas un dossier : ce n'est pas « objet absent ».
      if (!Files.isDirectory(root)) {
        throw new StorageContainerMissingException("info", "MissingRoot", null);
      }
      return Optional.empty();
    }
    Path path = real.get();
    try {
      // DV-7 : types bureautiques affinés d'après l'extension de la clé, comme à l'envoi.
      String type = MimeRefinement.refine(detector.detect(path), extensionOf(key));
      return Optional.of(new ObjectInfo(Files.size(path), type));
    } catch (NoSuchFileException e) {
      return Optional.empty();
    } catch (IOException e) {
      throw unavailable("info", e);
    }
  }

  private static String extensionOf(StorageKey key) {
    String value = key.value();
    String name = value.substring(value.lastIndexOf('/') + 1);
    int dot = name.lastIndexOf('.');
    return dot < 0 ? "" : name.substring(dot + 1);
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
    // Toutes les clés sont essayées, puis les erreurs sont agrégées comme en S3 (DV-30).
    int errors = 0;
    String firstCode = "Unknown";
    for (StorageKey key : new LinkedHashSet<>(keys)) {
      try {
        delete(key);
      } catch (StorageUnavailableException e) {
        if (errors++ == 0) {
          firstCode = e.errorCode();
        }
      }
    }
    if (errors > 0) {
      throw new StorageUnavailableException("deleteMany", errors, firstCode, null);
    }
  }

  @Override
  public void list(Consumer<StoredObject> consumer) {
    if (!Files.isDirectory(root)) {
      throw new StorageContainerMissingException("list", "MissingRoot", null);
    }
    try {
      Path realRoot = root.toRealPath();
      Files.walkFileTree(realRoot, new Lister(realRoot, consumer));
    } catch (IOException e) {
      throw new StorageUnavailableException("list", 0, e.getClass().getSimpleName(), e);
    }
  }

  /**
   * Parcours sans suivre les liens. Un fichier supprimé pendant le parcours est ignoré ; un dossier
   * illisible est une erreur : la liste serait incomplète.
   */
  private static final class Lister extends SimpleFileVisitor<Path> {
    private final Path root;
    private final Consumer<StoredObject> consumer;

    Lister(Path root, Consumer<StoredObject> consumer) {
      this.root = root;
      this.consumer = consumer;
    }

    @Override
    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
      if (attributes.isRegularFile()) {
        String path = root.relativize(file).toString().replace(File.separatorChar, '/');
        consumer.accept(new StoredObject(path, attributes.lastModifiedTime().toInstant()));
      }
      return FileVisitResult.CONTINUE;
    }

    @Override
    public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
      if (e instanceof NoSuchFileException) {
        return FileVisitResult.CONTINUE;
      }
      throw e;
    }
  }

  @Override
  public void download(StorageKey key, Path target) {
    Path real = fileToCopy("download", key);
    try (InputStream in = Files.newInputStream(real, LinkOption.NOFOLLOW_LINKS)) {
      Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
    } catch (NoSuchFileException e) {
      throw new ObjectNotFoundException();
    } catch (IOException e) {
      throw unavailable("download", e);
    }
  }

  @Override
  public InputStream openStream(StorageKey key) {
    Path real = fileToCopy("openStream", key);
    try {
      return Files.newInputStream(real, LinkOption.NOFOLLOW_LINKS);
    } catch (NoSuchFileException e) {
      throw new ObjectNotFoundException();
    } catch (IOException e) {
      throw unavailable("openStream", e);
    }
  }

  /**
   * Fichier réel d'une clé (DV-9) : liens symboliques résolus, le résultat doit rester sous la
   * racine réelle et être un fichier ordinaire. Absent, hors racine ou non ordinaire : vide.
   */
  private Optional<Path> realFile(StorageKey key) {
    try {
      Path realRoot = root.toRealPath();
      Path real = realRoot.resolve(key.value()).toRealPath();
      if (!real.startsWith(realRoot) || !Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS)) {
        return Optional.empty();
      }
      return Optional.of(real);
    } catch (NoSuchFileException | NotDirectoryException e) {
      return Optional.empty();
    } catch (FileSystemException e) {
      String reason = e.getReason();
      if (reason != null
          && (reason.contains("Not a directory") || reason.contains("Too many levels"))) {
        return Optional.empty();
      }
      throw unavailable("read", e);
    } catch (IOException e) {
      throw unavailable("read", e);
    }
  }

  /**
   * Fichier de {@code download} et {@code openStream} : {@link #realFile}, sauf qu'un parent qui
   * est un fichier ordinaire reste une panne du stockage (SC-ATTACH-024) et non un objet absent.
   */
  private Path fileToCopy(String operation, StorageKey key) {
    Optional<Path> real = realFile(key);
    if (real.isPresent()) {
      return real.get();
    }
    for (Path dir = pathOf(key).getParent();
        dir != null && !dir.equals(root);
        dir = dir.getParent()) {
      if (Files.isRegularFile(dir, LinkOption.NOFOLLOW_LINKS)) {
        throw new StorageUnavailableException(operation, 1, "NotDirectoryException", null);
      }
    }
    throw new ObjectNotFoundException();
  }

  @Override
  public ObjectStream read(StorageKey key) {
    Path real = realFile(key).orElseThrow(ObjectNotFoundException::new);
    try {
      long size = Files.size(real);
      InputStream in = Files.newInputStream(real, LinkOption.NOFOLLOW_LINKS);
      return new LocalObjectStream(in, size);
    } catch (NoSuchFileException e) {
      throw new ObjectNotFoundException();
    } catch (IOException e) {
      throw unavailable("read", e);
    }
  }

  /** Flux d'un fichier local ; l'abandon ferme simplement le fichier. */
  private static final class LocalObjectStream implements ObjectStream {
    private final InputStream in;
    private final long size;

    LocalObjectStream(InputStream in, long size) {
      this.in = in;
      this.size = size;
    }

    @Override
    public InputStream body() {
      return in;
    }

    @Override
    public long size() {
      return size;
    }

    @Override
    public void abort() {
      try {
        in.close();
      } catch (IOException e) {
        // Fermeture d'un flux abandonné : rien d'autre à faire.
      }
    }

    @Override
    public void close() throws IOException {
      in.close();
    }
  }

  @Override
  public Delivery deliveryFor(StorageKey key, String filename, boolean inline, String contentType) {
    Path path = realFile(key).orElseThrow(ObjectNotFoundException::new);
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
