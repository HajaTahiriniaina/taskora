package com.taskora.attachment.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Client de {@code POST /internal/imports/files} tel que le contrat le décrit, droits SQL du §4 de
 * l'ordre de travail T2 (accordés par root dans la base de test, puis retirés) et pannes par
 * déclencheurs.
 */
public final class TrelloImport {
  public static final String PATH = "/internal/imports/files";
  public static final String SECRET = "sentinelle-secret-import-" + Sentinels.hex(16);
  public static final String BOUNDARY = "frontiere-import-0123456789";
  public static final int BOARD = 9501;
  private static final AtomicInteger FILE_IDS = new AtomicInteger(1000);

  private static final List<String> COLUMN_GRANTS =
      List.of(
          "SELECT (description, cover_attachment_id), UPDATE (description, cover_attachment_id,"
              + " cover) ON taskora.card",
          "SELECT (id, card_id, content), UPDATE (content) ON taskora.comment");

  private TrelloImport() {}

  /** Droits de l'interrupteur {@code ATTACHMENT_GRANT_TRELLO_FILES=on}. */
  public static void grant() {
    AttachmentDatabase.rootExecute(
        COLUMN_GRANTS.stream().map(g -> "GRANT " + g + " TO 'attachment'@'%'").toList());
  }

  /** Retire exactement ce que {@link #grant()} a accordé (AttachmentDbPrivilegesIT). */
  public static void revoke() {
    AttachmentDatabase.rootExecute(
        COLUMN_GRANTS.stream().map(g -> "REVOKE " + g + " FROM 'attachment'@'%'").toList());
  }

  public static int nextFileId() {
    return FILE_IDS.incrementAndGet();
  }

  public static String trelloId(int fileId) {
    return String.format("%024x", fileId);
  }

  public static boolean receiptTableExists() {
    return AttachmentDatabase.count(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'attachment'"
                + " AND TABLE_NAME = 'import_file_receipt'")
        > 0;
  }

  public static void clearReceipts() {
    if (receiptTableExists()) {
      AttachmentDatabase.rootExecute(List.of("DELETE FROM attachment.import_file_receipt"));
    }
  }

  public static long receipts(int fileId) {
    return AttachmentDatabase.count(
        "SELECT COUNT(*) FROM attachment.import_file_receipt WHERE file_id = ?", fileId);
  }

  // ------------------------------------------------------------------ pannes

  /**
   * Déclencheur de test ({@code body} en SQL procédural, une instruction). Toujours retiré par le
   * test : {@code TaskoraSchemaUntouchedIT} compare les déclencheurs sur le même conteneur.
   */
  public static void trigger(String name, String event, String table, String body) {
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER "
                + schema(table)
                + "."
                + name
                + " "
                + event
                + " ON "
                + table
                + " FOR EACH ROW "
                + body));
  }

  public static void dropTrigger(String name, String table) {
    AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS " + schema(table) + "." + name));
  }

  private static String schema(String table) {
    return table.substring(0, table.indexOf('.'));
  }

  public static final String FAIL = "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne de test'";

  // ------------------------------------------------------------------ formulaire

  /**
   * Partie : {@code filename} nul pour un champ ; {@code content} en mémoire ou dans un fichier.
   */
  public record Part(String name, String filename, byte[] content, Path file) {
    long length() {
      try {
        return file == null ? content.length : Files.size(file);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    public byte[] head() {
      String disposition = "Content-Disposition: form-data; name=\"" + name + "\"";
      if (filename != null) {
        disposition += "; filename=\"" + filename + "\"\r\nContent-Type: application/octet-stream";
      }
      return ("--" + BOUNDARY + "\r\n" + disposition + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
    }
  }

  /** Formulaire et en-têtes d'une copie ; valide par défaut, chaque élément se remplace. */
  public static final class Copy {
    public final int fileId;
    public final List<Part> parts = new ArrayList<>();
    public final Map<String, String> headers = new LinkedHashMap<>();

    private Copy(int fileId) {
      this.fileId = fileId;
    }

    public static Copy of(int fileId, int boardId, int cardId) {
      Copy c = new Copy(fileId);
      c.field("boardId", String.valueOf(boardId));
      c.field("cardId", String.valueOf(cardId));
      c.field("trelloId", trelloId(fileId));
      c.field("name", "note.txt");
      c.field("date", "2026-05-04 12:34:56");
      c.field("cover", "false");
      c.field("uploaderId", String.valueOf(T2Data.ALICE));
      c.file("contenu de test".getBytes(StandardCharsets.UTF_8));
      c.headers.put("X-Internal-Secret", SECRET);
      c.headers.put("Idempotency-Key", "trello-file-" + fileId);
      c.headers.put("X-Import-Target", boardId + "/" + cardId + "/" + trelloId(fileId));
      c.headers.put("Content-Type", "multipart/form-data; boundary=" + BOUNDARY);
      return c;
    }

    public static Copy of(int cardId) {
      return of(nextFileId(), BOARD, cardId);
    }

    private Copy field(String name, String value) {
      parts.add(new Part(name, null, value.getBytes(StandardCharsets.UTF_8), null));
      return this;
    }

    public int index(String name) {
      for (int i = 0; i < parts.size(); i++) {
        if (parts.get(i).name().equals(name)) {
          return i;
        }
      }
      throw new IllegalStateException("partie absente : " + name);
    }

    /** Remplace la valeur d'un champ. */
    public Copy set(String name, byte[] value) {
      parts.set(index(name), new Part(name, null, value, null));
      return this;
    }

    public Copy set(String name, String value) {
      return set(name, value.getBytes(StandardCharsets.UTF_8));
    }

    public Copy remove(String name) {
      parts.remove(index(name));
      return this;
    }

    public Copy add(int index, Part part) {
      parts.add(index, part);
      return this;
    }

    public Copy file(byte[] content) {
      return putFile(new Part("file", "nom-ignore.bin", content, null));
    }

    public Copy file(Path content) {
      return putFile(new Part("file", "nom-ignore.bin", null, content));
    }

    public Copy filename(String filename) {
      Part f = parts.get(index("file"));
      return putFile(new Part("file", filename, f.content(), f.file()));
    }

    private Copy putFile(Part part) {
      parts.removeIf(p -> "file".equals(p.name()));
      parts.add(part);
      return this;
    }

    private byte[] tail() {
      return ("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8);
    }

    public long length() {
      return parts.stream().mapToLong(p -> p.head().length + p.length() + 2).sum() + tail().length;
    }

    /** Envoie le formulaire entier. */
    public void write(Wire wire) {
      for (Part p : parts) {
        if (!wire.send(p.head())) {
          return;
        }
        if (p.file() == null) {
          if (!wire.send(p.content())) {
            return;
          }
        } else {
          byte[] block = new byte[64 * 1024];
          try (InputStream in = Files.newInputStream(p.file())) {
            for (int n = in.read(block); n > 0; n = in.read(block)) {
              if (!wire.send(block, 0, n)) {
                return;
              }
            }
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        }
        if (!wire.send("\r\n".getBytes(StandardCharsets.US_ASCII))) {
          return;
        }
      }
      wire.send(tail());
      wire.end();
    }

    /** Début du corps : les {@code count} premières parties complètes. */
    public byte[] prefix(int count) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      for (Part p : parts.subList(0, count)) {
        out.writeBytes(p.head());
        out.writeBytes(p.content());
        out.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
      }
      return out.toByteArray();
    }

    public Wire open(int port, long declaredLength) {
      return new Wire(port, "POST", PATH, headers, declaredLength);
    }

    /** Envoi complet, longueur annoncée exacte. */
    public Wire.Answer send(int port) {
      try (Wire wire = open(port, length())) {
        Thread writer = Thread.ofVirtual().start(() -> write(wire));
        Wire.Answer answer = wire.answer(Duration.ofSeconds(120));
        writer.join(Duration.ofSeconds(30));
        return answer;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }
  }

  // ------------------------------------------------------------------ fichiers temporaires

  /**
   * Fichiers de {@code java.io.tmpdir} (hors dossiers des tests) qui contiennent {@code marker} :
   * quel que soit le nom choisi par le service, un reste d'envoi est trouvé par son contenu.
   */
  public static List<Path> temporaryFilesContaining(String marker) {
    Path root = Path.of(System.getProperty("java.io.tmpdir"));
    List<Path> found = new ArrayList<>();
    try (Stream<Path> walk = Files.list(root)) {
      walk.filter(p -> !p.getFileName().toString().startsWith("att-"))
          .forEach(p -> collect(p, marker, found, 0));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return found;
  }

  private static void collect(Path p, String marker, List<Path> found, int depth) {
    try {
      if (Files.isDirectory(p) && depth < 3) {
        try (Stream<Path> children = Files.list(p)) {
          children.forEach(c -> collect(c, marker, found, depth + 1));
        }
      } else if (Files.isRegularFile(p)
          && Files.size(p) < 4_000_000
          && new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1).contains(marker)) {
        found.add(p);
      }
    } catch (IOException | UncheckedIOException ignored) {
      // fichiers d'autres processus, illisibles ou disparus
    }
  }
}
