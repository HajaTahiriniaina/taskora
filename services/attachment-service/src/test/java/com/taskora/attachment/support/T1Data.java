package com.taskora.attachment.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Données synthétiques de T1 (comptes {@code @attachment-it.exemple.test}, identifiants à partir de
 * 9500) dans {@code taskora}, et objets dans le stockage des tests (dossier local ou s3mock). Les
 * lignes sont créées par le compte root (le compte {@code attachment} ne peut qu'insérer dans
 * {@code attachment}) ; {@link #reset()} les supprime dans l'ordre des clés étrangères.
 */
public final class T1Data {
  public static final int ALICE = 9501;
  public static final int BOB = 9502;
  public static final int EVE = 9503;
  public static final String BUCKET = "att-t1-it";
  public static final String PREFIX = "pfx/";
  /** Date de modification des fichiers locaux : mardi 1er décembre 2026, 10:00:00 GMT. */
  public static final Instant MTIME = Instant.parse("2026-12-01T10:00:00Z");

  public static final String LAST_MODIFIED = "Tue, 01 Dec 2026 10:00:00 GMT";
  private static final String STAMP = "'2026-12-01 10:00:00'";
  private static final AtomicInteger SEQ = new AtomicInteger();
  private static final SecureRandom RANDOM = new SecureRandom();

  private static Connection rootConnection;

  private T1Data() {}

  /** Connexion root unique et réutilisée (évite des dizaines de connexions TCP par classe). */
  private static synchronized Connection root() throws SQLException {
    if (rootConnection == null || !rootConnection.isValid(2)) {
      rootConnection = AttachmentDatabase.rootConnection();
    }
    return rootConnection;
  }

  private static synchronized void exec(List<String> statements) {
    try {
      Connection c = root();
      try (java.sql.Statement st = c.createStatement()) {
        for (String sql : statements) {
          st.execute(sql);
        }
      }
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec : " + e.getMessage(), e);
    }
  }

  /** Adresse du compte de test. */
  public static String email(int userId) {
    return "u" + userId + "@attachment-it.exemple.test";
  }

  /** Jeton Symfony du compte. */
  public static String token(int userId) {
    return Jwt.symfony(email(userId));
  }

  /** Clé de stockage neuve : {@code 2026/12/<32 hex>/<name>}. */
  public static String key(String name) {
    return "2026/12/" + hex32() + "/" + name;
  }

  private static String hex32() {
    byte[] b = new byte[12];
    RANDOM.nextBytes(b);
    return HexFormat.of().formatHex(b) + String.format("%08x", SEQ.incrementAndGet());
  }

  /** Ancienne clé d'image : {@code 2026/12/<32 hex>.<ext>}. */
  public static String legacyKey(String ext) {
    return "2026/12/" + hex32() + "." + ext;
  }

  // ------------------------------------------------------------------ stockage

  /** Dépôt d'objets d'un pilote. */
  public interface Store {
    /** Écrit un objet. */
    void put(String key, byte[] content);

    /** Écrit un objet à partir d'un fichier (gros volumes, sans le charger en mémoire). */
    void putFile(String key, Path source);

    /** Supprime un objet (absent : sans effet). */
    void delete(String key);

    /** Pilote. */
    String driver();
  }

  /** Dépôt dans le dossier du pilote local ({@code ATTACHMENT_LOCAL_DIR}). */
  public static Store local() {
    Path root = AttachmentContextTestBase.LOCAL_DIR;
    return new Store() {
      @Override
      public void put(String key, byte[] content) {
        try {
          Path target = root.resolve(key);
          Files.createDirectories(target.getParent());
          Files.write(target, content);
          Files.setLastModifiedTime(target, FileTime.from(MTIME));
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }

      @Override
      public void putFile(String key, Path source) {
        try {
          Path target = root.resolve(key);
          Files.createDirectories(target.getParent());
          Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
          Files.setLastModifiedTime(target, FileTime.from(MTIME));
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }

      @Override
      public void delete(String key) {
        try {
          Files.deleteIfExists(root.resolve(key));
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      }

      @Override
      public String driver() {
        return "local";
      }
    };
  }

  /** Dépôt dans s3mock (bucket {@link #BUCKET}, préfixe {@link #PREFIX}). */
  public static Store s3() {
    S3Mock.bucket(BUCKET);
    return new Store() {
      @Override
      public void put(String key, byte[] content) {
        try (S3Client s3 = S3Mock.client()) {
          s3.putObject(b -> b.bucket(BUCKET).key(PREFIX + key), RequestBody.fromBytes(content));
        }
      }

      @Override
      public void putFile(String key, Path source) {
        try (S3Client s3 = S3Mock.client()) {
          s3.putObject(b -> b.bucket(BUCKET).key(PREFIX + key), RequestBody.fromFile(source));
        }
      }

      @Override
      public void delete(String key) {
        try (S3Client s3 = S3Mock.client()) {
          s3.deleteObject(b -> b.bucket(BUCKET).key(PREFIX + key));
        }
      }

      @Override
      public String driver() {
        return "s3";
      }
    };
  }

  // ------------------------------------------------------------------ lignes SQL

  /** Supprime toutes les lignes de test (identifiants ≥ 9500), dans l'ordre des clés étrangères. */
  public static void reset() {
    AttachmentDatabase.container();
    exec(
        List.of(
            "DELETE FROM taskora.attachment WHERE id >= 9500 OR card_id >= 9500",
            "DELETE FROM taskora.card WHERE id >= 9500",
            "DELETE FROM taskora.board_list WHERE id >= 9500",
            "DELETE FROM taskora.board_member WHERE board_id >= 9500",
            "DELETE FROM taskora.board WHERE id >= 9500",
            "DELETE FROM taskora.`user` WHERE id >= 9500"));
  }

  /** Utilisateur {@code u<id>@attachment-it.exemple.test}. */
  public static void user(int id, String name) {
    exec(
        List.of(
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles,"
                + " created_at) VALUES ("
                + id
                + ", '"
                + email(id)
                + "', '"
                + name
                + "', 'hash-factice', '#6366f1', '[]', "
                + STAMP
                + ")"));
  }

  /** Tableau ; {@code trashed} le met dans la corbeille. */
  public static void board(int id, int ownerId, boolean trashed) {
    exec(
        List.of(
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id, deleted_at)"
                + " VALUES ("
                + id
                + ", 'Tableau "
                + id
                + "', 'blue', "
                + STAMP
                + ", "
                + ownerId
                + ", "
                + (trashed ? STAMP : "NULL")
                + ")"));
  }

  /** Appartenance ({@code owner}, {@code admin}, {@code member}). */
  public static void member(int boardId, int userId, String role) {
    exec(
        List.of(
            "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id)"
                + " VALUES ('"
                + role
                + "', 0, "
                + STAMP
                + ", "
                + boardId
                + ", "
                + userId
                + ")"));
  }

  /** Liste ; {@code trashed} la met dans la corbeille. */
  public static void list(int id, int boardId, boolean trashed) {
    exec(
        List.of(
            "INSERT INTO taskora.board_list (id, title, position, board_id, deleted_at) VALUES ("
                + id
                + ", 'Liste "
                + id
                + "', 1, "
                + boardId
                + ", "
                + (trashed ? STAMP : "NULL")
                + ")"));
  }

  /** Carte ; archivée et/ou dans la corbeille. */
  public static void card(
      int id, int boardId, int listId, boolean archived, boolean trashed) {
    exec(
        List.of(
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at,"
                + " list_id, number, board_id, archived_at, deleted_at) VALUES ("
                + id
                + ", 'Carte "
                + id
                + "', 1, 0, 'none', "
                + STAMP
                + ", "
                + listId
                + ", "
                + id
                + ", "
                + boardId
                + ", "
                + (archived ? STAMP : "NULL")
                + ", "
                + (trashed ? STAMP : "NULL")
                + ")"));
  }

  /** Pièce jointe (ligne seule : l'objet est écrit par {@link Store#put}). */
  public static void attachment(
      int id,
      int cardId,
      String name,
      String storageKey,
      long size,
      String thumbKey,
      String previewKey) {
    try {
      Connection c = root();
      try (PreparedStatement ps =
            c.prepareStatement(
                "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size,"
                    + " created_at, card_id, uploader_id, thumb_key, preview_key) VALUES (?, ?, ?,"
                    + " 'application/octet-stream', ?, '2026-12-01 10:00:00', ?, ?, ?, ?)")) {
        ps.setInt(1, id);
        ps.setString(2, name);
        ps.setString(3, storageKey);
        ps.setLong(4, size);
        ps.setInt(5, cardId);
        ps.setInt(6, ALICE);
        ps.setString(7, thumbKey);
        ps.setString(8, previewKey);
        ps.executeUpdate();
      }
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec : " + e.getMessage(), e);
    }
  }

  /** Ligne simple : ni miniature ni aperçu. */
  public static void attachment(int id, int cardId, String name, String storageKey, long size) {
    attachment(id, cardId, name, storageKey, size, null, null);
  }

  /**
   * Jeu de référence de l'accès : Alice (propriétaire) et Bob (membre) du tableau 9501, Eve
   * étrangère ; carte 9501 normale, 9502 archivée, 9503 dans la corbeille, 9504 dans une liste
   * (9502) dans la corbeille ; tableau 9502 dans la corbeille (liste 9503, carte 9505).
   */
  public static void accessWorld() {
    reset();
    user(ALICE, "Alice");
    user(BOB, "Bob");
    user(EVE, "Eve");
    board(9501, ALICE, false);
    member(9501, ALICE, "owner");
    member(9501, BOB, "member");
    board(9502, ALICE, true);
    member(9502, ALICE, "owner");
    list(9501, 9501, false);
    list(9502, 9501, true);
    list(9503, 9502, false);
    card(9501, 9501, 9501, false, false);
    card(9502, 9501, 9501, true, false);
    card(9503, 9501, 9501, false, true);
    card(9504, 9501, 9502, false, false);
    card(9505, 9502, 9503, false, false);
  }

  /** Octets déterministes de {@code length} octets (formule de l'oracle O18). */
  public static byte[] pattern(int length) {
    byte[] b = new byte[length];
    for (int i = 0; i < length; i++) {
      b[i] = (byte) ((31 * i + 17 * (i >> 8)) & 0xFF);
    }
    return b;
  }
}
