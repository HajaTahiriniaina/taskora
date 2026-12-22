package com.taskora.notification.support;

import java.util.ArrayList;
import java.util.List;

/**
 * Données synthétiques de T1 (comptes {@code u<id>@notification-it.exemple.test}, identifiants à
 * partir de 9600, notifications à partir de 90000) dans {@code taskora}, écrites par le compte root
 * (le compte {@code notification} ne peut ni créer un compte, ni un tableau, ni une notification).
 */
public final class NotifData {
  public static final int BOB = 9601;
  public static final int CARLA = 9602;
  public static final int ALICE = 9603;

  /** Tableau normal d'Alice, avec la liste 9601 et la carte 9601. */
  public static final int BOARD = 9601;

  /** Tableau d'Alice dans la corbeille, avec la carte 9602. */
  public static final int TRASHED_BOARD = 9602;

  public static final int CARD = 9601;
  public static final int CARD_IN_TRASHED_BOARD = 9602;

  /** Carte du tableau normal, elle-même dans la corbeille. */
  public static final int TRASHED_CARD = 9603;

  /** Première identité de notification ({@code id = BASE + n}). */
  public static final int BASE = 90000;

  public static final String STAMP = "2026-12-01 10:00:00";

  private NotifData() {}

  /** Adresse du compte de test. */
  public static String email(int userId) {
    return "u" + userId + "@notification-it.exemple.test";
  }

  /** Jeton Symfony du compte. */
  public static String token(int userId) {
    return Jwt.symfony(email(userId));
  }

  /** Échappe une chaîne pour un littéral SQL (valeurs de test seulement). */
  public static String lit(String s) {
    return s == null ? "NULL" : "'" + s.replace("\\", "\\\\").replace("'", "''") + "'";
  }

  public static void exec(String... statements) {
    NotificationDatabase.container();
    NotificationDatabase.rootExecute(List.of(statements));
  }

  /** Supprime toutes les lignes de test, dans l'ordre des clés étrangères. */
  public static void reset() {
    exec(
        "DELETE FROM taskora.notification WHERE id >= " + BASE + " OR recipient_id >= 9600",
        "DELETE FROM taskora.card WHERE id >= 9600",
        "DELETE FROM taskora.board_list WHERE id >= 9600",
        "DELETE FROM taskora.board_member WHERE board_id >= 9600",
        "DELETE FROM taskora.board WHERE id >= 9600",
        "DELETE FROM taskora.`user` WHERE id >= 9600");
  }

  public static void user(int id, String name) {
    exec(
        "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
            + " VALUES ("
            + id
            + ", "
            + lit(email(id))
            + ", "
            + lit(name)
            + ", 'hash-factice', '#6366f1', '[]', '"
            + STAMP
            + "')");
  }

  public static void board(int id, int ownerId, String title, boolean trashed) {
    exec(
        "INSERT INTO taskora.board (id, title, background, created_at, owner_id, deleted_at)"
            + " VALUES ("
            + id
            + ", "
            + lit(title)
            + ", 'blue', '"
            + STAMP
            + "', "
            + ownerId
            + ", "
            + (trashed ? "'" + STAMP + "'" : "NULL")
            + ")");
  }

  public static void list(int id, int boardId) {
    exec(
        "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES ("
            + id
            + ", 'Liste "
            + id
            + "', 1, "
            + boardId
            + ")");
  }

  public static void card(int id, int boardId, int listId, boolean trashed) {
    exec(
        "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
            + " number, board_id, deleted_at) VALUES ("
            + id
            + ", 'Carte "
            + id
            + "', 1, 0, 'none', '"
            + STAMP
            + "', "
            + listId
            + ", "
            + id
            + ", "
            + boardId
            + ", "
            + (trashed ? "'" + STAMP + "'" : "NULL")
            + ")");
  }

  /** Ligne de {@code notification} ({@code actor}, {@code board}, {@code card} nuls permis). */
  public static String notificationSql(
      int id,
      String type,
      String message,
      boolean read,
      String createdAt,
      int recipient,
      Integer actor,
      Integer board,
      Integer card) {
    return "INSERT INTO taskora.notification (id, type, message, is_read, created_at, recipient_id,"
        + " actor_id, board_id, card_id) VALUES ("
        + id
        + ", "
        + lit(type)
        + ", "
        + lit(message)
        + ", "
        + (read ? 1 : 0)
        + ", '"
        + createdAt
        + "', "
        + recipient
        + ", "
        + (actor == null ? "NULL" : actor)
        + ", "
        + (board == null ? "NULL" : board)
        + ", "
        + (card == null ? "NULL" : card)
        + ")";
  }

  public static void notification(
      int id,
      String type,
      String message,
      boolean read,
      String createdAt,
      int recipient,
      Integer actor,
      Integer board,
      Integer card) {
    exec(notificationSql(id, type, message, read, createdAt, recipient, actor, board, card));
  }

  /** Notification simple pour {@code recipient} : acteur Alice, tableau et carte normaux. */
  public static void simple(int id, int recipient, boolean read, String createdAt) {
    notification(
        id, "card_comment", "Message " + id, read, createdAt, recipient, ALICE, BOARD, CARD);
  }

  /** Lignes SQL de {@code count} notifications consécutives à partir de {@code firstId}. */
  public static List<String> simpleRows(
      int firstId, int count, int recipient, int unread, String firstStamp) {
    List<String> rows = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      // du plus ancien au plus récent : une minute d'écart, les {@code unread} dernières non lues
      String stamp = firstStamp.substring(0, 14) + String.format("%02d", i % 60) + ":00";
      boolean read = i < count - unread;
      rows.add(
          notificationSql(
              firstId + i,
              "card_comment",
              "Message " + (firstId + i),
              read,
              stamp,
              recipient,
              ALICE,
              BOARD,
              CARD));
    }
    return rows;
  }

  /**
   * Monde de référence : Bob, Carla et Alice (propriétaire) ; tableau 9601 normal (liste 9601,
   * cartes 9601 normale et 9603 dans la corbeille) ; tableau 9602 dans la corbeille (liste 9602,
   * carte 9602).
   */
  public static void world() {
    reset();
    user(BOB, "Bob");
    user(CARLA, "Carla");
    user(ALICE, "Alice");
    board(BOARD, ALICE, "Tableau Alpha", false);
    list(9601, BOARD);
    card(CARD, BOARD, 9601, false);
    card(TRASHED_CARD, BOARD, 9601, true);
    board(TRASHED_BOARD, ALICE, "Tableau Corbeille", true);
    list(9602, TRASHED_BOARD);
    card(CARD_IN_TRASHED_BOARD, TRASHED_BOARD, 9602, false);
  }

  /** Nombre de lignes de {@code notification} d'un destinataire. */
  public static long rows(int recipient) {
    return NotificationDatabase.count(
        "SELECT COUNT(*) FROM taskora.notification WHERE recipient_id = ?", recipient);
  }

  /** Nombre de non lues d'un destinataire. */
  public static long unread(int recipient) {
    return NotificationDatabase.count(
        "SELECT COUNT(*) FROM taskora.notification WHERE recipient_id = ? AND is_read = 0",
        recipient);
  }
}
