package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.domain.model.TemporaryFileLayout;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fichiers temporaires d'envoi : dossier propre au service sous {@code java.io.tmpdir}, en {@code
 * 0700}, fichiers en {@code 0600}. Les miniatures vivent dans le même dossier.
 */
final class TemporaryFiles {
  private static final Logger LOG = LoggerFactory.getLogger(TemporaryFiles.class);
  // Marge : un autre conteneur sur le même volume peut avoir un envoi en cours.
  private static final Duration ORPHAN_AGE = Duration.ofHours(1);

  private TemporaryFiles() {}

  static Path create(String prefix, String suffix) throws IOException {
    Path directory =
        Files.createDirectories(
            directory(),
            PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString(TemporaryFileLayout.DIRECTORY_PERMISSIONS)));
    return Files.createTempFile(
        directory,
        prefix,
        suffix,
        PosixFilePermissions.asFileAttribute(
            PosixFilePermissions.fromString(TemporaryFileLayout.FILE_PERMISSIONS)));
  }

  static void purgeOrphans() {
    Path directory = directory();
    if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
      return;
    }
    Instant limit = Instant.now().minus(ORPHAN_AGE);
    int failed = 0;
    try (DirectoryStream<Path> files =
        Files.newDirectoryStream(
            directory,
            "{"
                + TemporaryFileLayout.UPLOAD_PREFIX
                + ","
                + TemporaryFileLayout.THUMBNAIL_PREFIX
                + ","
                + TemporaryFileLayout.PREVIEW_PREFIX
                + "}*")) {
      for (Path file : files) {
        try {
          if (Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS)
              .toInstant()
              .isBefore(limit)) {
            Files.deleteIfExists(file);
          }
        } catch (IOException e) {
          failed++;
        }
      }
    } catch (IOException e) {
      failed++;
    }
    if (failed > 0) {
      LOG.warn("orphan temporary files not deleted, count={}", failed);
    }
  }

  private static Path directory() {
    return Path.of(System.getProperty("java.io.tmpdir"), TemporaryFileLayout.DIRECTORY);
  }
}
