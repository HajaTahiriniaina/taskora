package com.taskora.imports.adapter.out.storage;

import com.taskora.imports.application.port.out.TemporaryFilePort;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/** Fichiers de téléchargement dans {@code java.io.tmpdir}. */
public class LocalTemporaryFiles implements TemporaryFilePort {

  @Override
  public TemporaryFile create() {
    try {
      return new LocalFile(
          Files.createTempFile(
              "trello-",
              ".part",
              PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private record LocalFile(Path path) implements TemporaryFile {
    @Override
    public OutputStream sink() {
      try {
        return Files.newOutputStream(path);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    @Override
    public void close() {
      try {
        Files.deleteIfExists(path);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }
  }
}
