package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.UploadedFile;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import com.taskora.attachment.domain.model.TemporaryFileLayout;
import jakarta.servlet.http.HttpServletRequest;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.apache.tomcat.util.http.fileupload.MultipartStream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lit le champ {@code file} d'un corps {@code multipart/form-data} comme PHP (A-ATT-20), en flux
 * vers {@code java.io.tmpdir}. Les en-têtes de partie sont lus ici et non par {@code
 * Request#getParts} : Tomcat refuse tout l'envoi quand le {@code filename} contient un NUL (PHP
 * l'accepte) et réécrit les antislashs et les blancs du nom.
 *
 * <p>Une instance par requête ; {@link #close()} supprime le fichier temporaire sur tous les
 * chemins (succès, refus, panne, coupure).
 */
final class MultipartFileReceiver implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(MultipartFileReceiver.class);
  static final long MAX_FILE = 104_857_600L;
  static final long MAX_REQUEST = 110_100_480L;
  private static final int MAX_PART_HEADERS = 64 * 1024;
  // Au-delà de ce que PHP analyse (max_multipart_body_parts : 1 020 par défaut), marge comprise.
  static final int MAX_PARTS = 5_000;
  // max_file_uploads de PHP : les fichiers suivants sont ignorés, sans fichier temporaire.
  static final int MAX_FILE_UPLOADS = 20;

  private @Nullable Path temporary;

  /**
   * Reçoit le fichier.
   *
   * @param request requête dont le corps n'a pas encore été lu
   * @return fichier reçu, valable jusqu'à {@link #close()}
   * @throws InvalidRequestException corps non multipart, interrompu, sans fichier ou trop gros
   */
  UploadedFile receive(HttpServletRequest request) {
    String boundary = boundary(request.getContentType());
    if (boundary == null || request.getContentLengthLong() > MAX_REQUEST) {
      throw missing();
    }
    UploadedFile found = null;
    try {
      MultipartStream stream =
          new MultipartStream(
              new BoundedInput(request.getInputStream()),
              boundary.getBytes(StandardCharsets.ISO_8859_1),
              new MultipartStream.ProgressNotifier((read, length, items) -> {}, -1L));
      stream.setHeaderEncoding(StandardCharsets.UTF_8.name());
      stream.setPartHeaderSizeMax(MAX_PART_HEADERS);
      int parts = 0;
      int files = 0;
      boolean next = stream.skipPreamble();
      while (next) {
        if (++parts > MAX_PARTS) {
          throw missing();
        }
        Disposition part = Disposition.of(stream.readHeaders());
        String filename = part.filename();
        boolean upload = filename != null && !filename.isEmpty();
        if (upload && ++files > MAX_FILE_UPLOADS) {
          stream.discardBodyData();
        } else if (filename != null && "file".equals(part.name())) {
          found = filePart(stream, filename);
        } else {
          if (filename != null && part.name().startsWith("file[")) {
            // PHP : « file » devient un tableau, qui n'est pas un fichier envoyé.
            discardTemporary();
            found = null;
          }
          stream.discardBodyData();
        }
        next = stream.readBoundary();
      }
    } catch (TemporaryFileException e) {
      throw new UncheckedIOException(e.cause());
    } catch (IOException | RuntimeException e) {
      throw missing();
    }
    if (found == null) {
      throw missing();
    }
    return found;
  }

  /**
   * Une partie {@code file} : la dernière l'emporte ; vide de nom ou trop grosse : aucun fichier.
   */
  private @Nullable UploadedFile filePart(MultipartStream stream, String filename)
      throws IOException {
    discardTemporary();
    if (filename.isEmpty()) {
      stream.discardBodyData();
      return null;
    }
    Path path;
    OutputStream file;
    try {
      path = TemporaryFiles.create(TemporaryFileLayout.UPLOAD_PREFIX, ".part");
      temporary = path;
      file = Files.newOutputStream(path);
    } catch (IOException e) {
      throw new TemporaryFileException(e);
    }
    BoundedFile out = new BoundedFile(file);
    try (out) {
      stream.readBodyData(out);
    }
    if (out.written > MAX_FILE) {
      discardTemporary();
      return null;
    }
    return new UploadedFile(filename, path, out.written);
  }

  private void discardTemporary() {
    Path path = temporary;
    temporary = null;
    if (path != null) {
      try {
        Files.deleteIfExists(path);
      } catch (IOException e) {
        LOG.warn("temporary file not deleted, count=1");
      }
    }
  }

  @Override
  public void close() {
    discardTemporary();
  }

  private static InvalidRequestException missing() {
    return new InvalidRequestException(InvalidRequestException.MISSING_FILE);
  }

  static @Nullable String boundary(@Nullable String contentType) {
    if (contentType == null
        || !contentType.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
      return null;
    }
    String value = Disposition.parameter(contentType, "boundary");
    return value == null || value.isEmpty() ? null : value;
  }

  /** Corps de la requête, borné à {@code post_max_size}. */
  private static final class BoundedInput extends FilterInputStream {
    private long remaining = MAX_REQUEST;

    BoundedInput(InputStream in) {
      super(in);
    }

    @Override
    public int read() throws IOException {
      int b = super.read();
      if (b >= 0) {
        count(1);
      }
      return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      int n = super.read(b, off, len);
      if (n > 0) {
        count(n);
      }
      return n;
    }

    private void count(int n) throws IOException {
      remaining -= n;
      if (remaining < 0) {
        throw new IOException("request too large");
      }
    }
  }

  /** Fichier borné : au-delà de la limite, les octets sont comptés mais plus écrits. */
  private static final class BoundedFile extends OutputStream {
    private final OutputStream out;
    private long written;

    BoundedFile(OutputStream out) {
      this.out = out;
    }

    @Override
    public void write(int b) throws IOException {
      write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
      written += len;
      if (written <= MAX_FILE) {
        try {
          out.write(b, off, len);
        } catch (IOException e) {
          throw new TemporaryFileException(e);
        }
      }
    }

    @Override
    public void close() throws IOException {
      try {
        out.close();
      } catch (IOException e) {
        throw new TemporaryFileException(e);
      }
    }
  }

  /** Échec d'écriture sur le disque temporaire : une panne (500), pas un corps invalide. */
  private static final class TemporaryFileException extends IOException {
    @java.io.Serial private static final long serialVersionUID = 1L;

    private final IOException cause;

    TemporaryFileException(IOException cause) {
      super(cause);
      this.cause = cause;
    }

    IOException cause() {
      return cause;
    }
  }

  /** {@code name} et {@code filename} d'un {@code Content-Disposition} de partie. */
  record Disposition(String name, @Nullable String filename) {
    static Disposition of(String headers) {
      for (String line : headers.split("\r\n", -1)) {
        int colon = line.indexOf(':');
        if (colon > 0 && "content-disposition".equalsIgnoreCase(line.substring(0, colon).strip())) {
          String value = line.substring(colon + 1);
          String name = parameter(value, "name");
          return new Disposition(name == null ? "" : name, parameter(value, "filename"));
        }
      }
      return new Disposition("", null);
    }

    /** Valeur d'un paramètre, comme {@code php_ap_getword_conf} : guillemets et échappements. */
    static @Nullable String parameter(String header, String wanted) {
      int i = 0;
      int n = header.length();
      while (i < n) {
        int start = i;
        while (i < n && header.charAt(i) != '=' && header.charAt(i) != ';') {
          i++;
        }
        final String key = header.substring(start, i).strip();
        if (i >= n || header.charAt(i) == ';') {
          i++;
          continue;
        }
        i++;
        while (i < n && (header.charAt(i) == ' ' || header.charAt(i) == '\t')) {
          i++;
        }
        StringBuilder value = new StringBuilder();
        if (i < n && (header.charAt(i) == '"' || header.charAt(i) == '\'')) {
          char quote = header.charAt(i++);
          while (i < n && header.charAt(i) != quote) {
            if (header.charAt(i) == '\\'
                && i + 1 < n
                && (header.charAt(i + 1) == '\\' || header.charAt(i + 1) == quote)) {
              i++;
            }
            value.append(header.charAt(i++));
          }
        } else {
          while (i < n && header.charAt(i) != ';' && header.charAt(i) != ',') {
            value.append(header.charAt(i++));
          }
          value = new StringBuilder(value.toString().strip());
        }
        while (i < n && header.charAt(i) != ';') {
          i++;
        }
        i++;
        if (key.equalsIgnoreCase(wanted)) {
          return value.toString();
        }
      }
      return null;
    }
  }
}
