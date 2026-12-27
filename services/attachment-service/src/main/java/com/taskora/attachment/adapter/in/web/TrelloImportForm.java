package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.ImportTrelloFileUseCase.NewFile;
import com.taskora.attachment.application.port.in.UploadedFile;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import com.taskora.attachment.domain.model.ImportTarget;
import com.taskora.attachment.domain.model.TemporaryFileLayout;
import jakarta.servlet.http.HttpServletRequest;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.apache.tomcat.util.http.fileupload.MultipartStream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Formulaire de {@code /internal/imports/files} : champs d'abord, {@code file} en dernier, chaque
 * élément compté avant d'être gardé (8 parties, 4 Kio par champ, 8 Kio d'en-têtes, 100 Mio de
 * fichier, 1 Mio pour le reste). Les champs sont contrôlés avant la lecture du fichier.
 *
 * <p>Aucun flux de partie n'est fermé après un refus : la fermeture lirait la suite du corps.
 */
final class TrelloImportForm implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(TrelloImportForm.class);
  private static final long MIB = 1024L * 1024;
  static final long MAX_FILE = 100 * MIB;
  static final long MAX_BODY = 101 * MIB;
  private static final long MAX_BEFORE_FILE = MIB;
  private static final int MAX_PARTS = 8;
  private static final int MAX_FIELD = 4096;
  private static final int MAX_PART_HEADERS = 8192;
  private static final int MAX_NAME = 255;

  private static final List<String> REQUIRED =
      List.of("boardId", "cardId", "trelloId", "name", "date", "cover");
  private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,9}");
  private static final Pattern TRELLO_ID = Pattern.compile("[a-f0-9]{24}");
  private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
  private static final DateTimeFormatter WALL =
      DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

  private @Nullable Path temporary;

  /** Corps, fichier ou reste au-delà de sa borne : 413. */
  static final class TooLarge extends RuntimeException {
    @java.io.Serial private static final long serialVersionUID = 1L;
  }

  /**
   * Lit le formulaire.
   *
   * @param request requête dont le corps n'a pas encore été lu
   * @param boundary frontière annoncée
   * @param target cible des en-têtes, à laquelle les champs doivent être égaux
   * @param beforeFile contrôle des références, avec l'auteur, avant la lecture du fichier
   * @return fichier à copier, valable jusqu'à {@link #close()}
   */
  NewFile read(
      HttpServletRequest request,
      String boundary,
      ImportTarget target,
      Consumer<@Nullable Long> beforeFile) {
    Map<String, String> fields = new HashMap<>();
    try {
      Budget input = new Budget(request.getInputStream());
      MultipartStream stream =
          new MultipartStream(
              input,
              boundary.getBytes(StandardCharsets.ISO_8859_1),
              new MultipartStream.ProgressNotifier((read, length, items) -> {}, -1L));
      stream.setHeaderEncoding(StandardCharsets.UTF_8.name());
      stream.setPartHeaderSizeMax(MAX_PART_HEADERS);
      int parts = 0;
      boolean next = stream.skipPreamble();
      while (next) {
        if (++parts > MAX_PARTS) {
          throw invalidBody();
        }
        String name = MultipartFileReceiver.Disposition.of(stream.readHeaders()).name();
        if ("file".equals(name)) {
          return file(stream, input, target, fields, beforeFile);
        }
        if (!(REQUIRED.contains(name) || "uploaderId".equals(name)) || fields.containsKey(name)) {
          throw invalidBody();
        }
        InputStream part = stream.newInputStream();
        byte[] value = part.readNBytes(MAX_FIELD + 1);
        if (value.length > MAX_FIELD) {
          throw invalid(name);
        }
        part.close();
        fields.put(name, value(name, value));
        next = stream.readBoundary();
      }
    } catch (IOException e) {
      // Corps coupé ou mal formé.
      throw invalidBody();
    } catch (IllegalArgumentException e) {
      // Frontière refusée par l'analyseur.
      throw invalidBody();
    }
    throw invalidBody();
  }

  private NewFile file(
      MultipartStream stream,
      Budget input,
      ImportTarget target,
      Map<String, String> fields,
      Consumer<@Nullable Long> beforeFile)
      throws IOException {
    String boardId = fields.get("boardId");
    String cardId = fields.get("cardId");
    String trelloId = fields.get("trelloId");
    String name = fields.get("name");
    String date = fields.get("date");
    String cover = fields.get("cover");
    if (boardId == null
        || cardId == null
        || trelloId == null
        || name == null
        || date == null
        || cover == null) {
      throw invalidBody();
    }
    requireSame("boardId", boardId, String.valueOf(target.boardId()));
    requireSame("cardId", cardId, String.valueOf(target.cardId()));
    requireSame("trelloId", trelloId, target.trelloId());
    String uploader = fields.get("uploaderId");
    Long uploaderId = uploader == null ? null : Long.valueOf(uploader);
    beforeFile.accept(uploaderId);

    input.limit = MAX_BODY;
    long size = 0;
    Path path;
    OutputStream out;
    try {
      path = TemporaryFiles.create(TemporaryFileLayout.UPLOAD_PREFIX, ".part");
      temporary = path;
      out = Files.newOutputStream(path);
    } catch (IOException e) {
      // Panne du disque temporaire : 500, pas un corps invalide.
      throw new UncheckedIOException(e);
    }
    try (OutputStream file = out;
        InputStream part = new ClosedWhenRead(stream.newInputStream())) {
      byte[] block = new byte[64 * 1024];
      for (int n = part.read(block); n >= 0; n = part.read(block)) {
        size += n;
        if (size > MAX_FILE) {
          throw new TooLarge();
        }
        write(file, block, n);
      }
    }
    if (stream.readBoundary()) {
      throw invalidBody();
    }
    return new NewFile(
        name,
        LocalDateTime.parse(date, WALL),
        "true".equals(cover),
        uploaderId,
        new UploadedFile(name, path, size));
  }

  private static void write(OutputStream file, byte[] block, int length) {
    try {
      file.write(block, 0, length);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Valeur d'un champ, contrôlée ; l'erreur nomme le champ, jamais la valeur. */
  private static String value(String name, byte[] bytes) {
    String value;
    try {
      value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    } catch (CharacterCodingException e) {
      throw invalid(name);
    }
    boolean valid =
        switch (name) {
          case "trelloId" -> TRELLO_ID.matcher(value).matches();
          case "name" -> !value.isEmpty() && value.codePointCount(0, value.length()) <= MAX_NAME;
          case "date" -> wallTime(value);
          case "cover" -> "true".equals(value) || "false".equals(value);
          default -> isId(value);
        };
    if (!valid) {
      throw invalid(name);
    }
    return value;
  }

  /** Identifiant {@code INT} positif, sans zéro de tête. */
  static boolean isId(String value) {
    return ID.matcher(value).matches() && Long.parseLong(value) <= Integer.MAX_VALUE;
  }

  private static boolean wallTime(String value) {
    if (!DATE.matcher(value).matches()) {
      return false;
    }
    try {
      LocalDateTime.parse(value, WALL);
      return true;
    } catch (DateTimeException e) {
      return false;
    }
  }

  private static void requireSame(String field, String value, String expected) {
    if (!value.equals(expected)) {
      throw invalid(field);
    }
  }

  private static InvalidRequestException invalid(String field) {
    return new InvalidRequestException("Le champ \"" + field + "\" est invalide.");
  }

  static InvalidRequestException invalidBody() {
    return new InvalidRequestException("Corps invalide.");
  }

  @Override
  public void close() {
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

  /**
   * Flux d'une partie dont la fermeture n'a d'effet qu'après la frontière : celle de l'analyseur
   * lit tout le reste de la partie, ce qu'un corps refusé ne doit pas subir.
   */
  private static final class ClosedWhenRead extends FilterInputStream {
    private boolean ended;

    ClosedWhenRead(InputStream part) {
      super(part);
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      int n = super.read(b, off, len);
      ended = n < 0;
      return n;
    }

    @Override
    public void close() throws IOException {
      if (ended) {
        super.close();
      }
    }
  }

  /** Corps de la requête, borné : 1 Mio avant le fichier, 101 Mio en tout. */
  private static final class Budget extends FilterInputStream {
    private long limit = MAX_BEFORE_FILE;
    private long read;

    Budget(InputStream in) {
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

    private void count(int n) {
      read += n;
      if (read > limit) {
        throw new TooLarge();
      }
    }
  }
}
