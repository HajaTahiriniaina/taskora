package com.taskora.attachment.support;

import com.taskora.attachment.adapter.in.web.AttachmentJson;
import com.taskora.attachment.domain.model.AttachmentRow;
import com.taskora.attachment.domain.model.AttachmentView;
import com.taskora.attachment.domain.model.UserSummaryRow;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Données de T2 : le monde d'accès de T1 ({@link T1Data#accessWorld()}) complété de Carla (membre),
 * de Bob promu {@code admin}, d'un tableau d'Eve (9510) et d'une table d'outbox vide. Identifiants
 * de test à partir de 9500.
 */
public final class T2Data {
  public static final int ALICE = T1Data.ALICE;
  public static final int BOB = T1Data.BOB;
  public static final int EVE = T1Data.EVE;
  public static final int CARLA = 9504;

  /** Carte normale du tableau 9501. */
  public static final int CARD = 9501;

  /** Carte archivée. */
  public static final int CARD_ARCHIVED = 9502;

  /** Carte dans la corbeille. */
  public static final int CARD_TRASHED = 9503;

  /** Carte d'une liste dans la corbeille. */
  public static final int CARD_LIST_TRASHED = 9504;

  /** Carte d'un tableau dans la corbeille. */
  public static final int CARD_BOARD_TRASHED = 9505;

  /** Carte du tableau d'Eve. */
  public static final int CARD_EVE = 9510;

  private T2Data() {}

  /** Alice owner, Bob admin, Carla member du tableau 9501 ; Eve étrangère. */
  public static void world() {
    T1Data.accessWorld();
    T1Data.user(CARLA, "Carla");
    T1Data.member(9501, CARLA, "member");
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.board_member SET role = 'admin' WHERE user_id = 9502"));
    T1Data.board(9510, EVE, false);
    T1Data.member(9510, EVE, "owner");
    T1Data.list(9510, 9510, false);
    T1Data.card(CARD_EVE, 9510, 9510, false, false);
    clearOutbox();
  }

  /** Jeton Symfony de l'utilisateur. */
  public static String token(int user) {
    return T1Data.token(user);
  }

  /** Lignes {@code attachment} d'une carte, par identifiant. */
  public static List<Map<String, Object>> rows(int cardId) {
    return AttachmentDatabase.query(
        "SELECT * FROM taskora.attachment WHERE card_id = ? ORDER BY id", cardId);
  }

  /** Ligne {@code attachment}. */
  public static Map<String, Object> row(long id) {
    List<Map<String, Object>> r =
        AttachmentDatabase.query("SELECT * FROM taskora.attachment WHERE id = ?", id);
    return r.isEmpty() ? null : r.getFirst();
  }

  /** Nombre de lignes {@code attachment} (tout le monde de test). */
  public static long attachmentCount() {
    return AttachmentDatabase.count(
        "SELECT COUNT(*) FROM taskora.attachment WHERE card_id >= 9500");
  }

  /** Activités d'une carte, par identifiant. */
  public static List<Map<String, Object>> activities(int cardId) {
    return AttachmentDatabase.query(
        "SELECT card_id, actor_id, type, data, created_at, external_actor FROM taskora.activity"
            + " WHERE card_id = ? ORDER BY id",
        cardId);
  }

  /** Nombre d'activités de tout le monde de test. */
  public static long activityCount() {
    return AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.activity WHERE card_id >= 9500");
  }

  /** Événements d'outbox, par identifiant. */
  public static List<Map<String, Object>> outbox() {
    return AttachmentDatabase.query("SELECT * FROM attachment.outbox_message ORDER BY id");
  }

  /** Remet l'outbox à zéro. */
  public static void clearOutbox() {
    // La table n'existe qu'après le démarrage du service (Flyway) : rien à vider avant.
    if (AttachmentDatabase.count(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'attachment'"
                + " AND TABLE_NAME = 'outbox_message'")
        > 0) {
      AttachmentDatabase.rootExecute(List.of("DELETE FROM attachment.outbox_message"));
    }
  }

  /** Ligne lue en base, au format du domaine (auteur joint). */
  public static AttachmentRow asRow(Map<String, Object> m) {
    Object uid = m.get("uploader_id");
    UserSummaryRow uploader = null;
    if (uid != null) {
      List<Map<String, Object>> u =
          AttachmentDatabase.query(
              "SELECT id, email, name, avatar_color FROM taskora.`user` WHERE id = ?", uid);
      if (!u.isEmpty()) {
        Map<String, Object> r = u.getFirst();
        uploader =
            new UserSummaryRow(
                ((Number) r.get("id")).longValue(),
                (String) r.get("email"),
                (String) r.get("name"),
                (String) r.get("avatar_color"));
      }
    }
    Object created = m.get("created_at");
    LocalDateTime at =
        created instanceof java.sql.Timestamp t ? t.toLocalDateTime() : (LocalDateTime) created;
    return new AttachmentRow(
        ((Number) m.get("id")).longValue(),
        ((Number) m.get("card_id")).longValue(),
        uid == null ? null : ((Number) uid).longValue(),
        m.get("comment_id") == null ? null : ((Number) m.get("comment_id")).longValue(),
        (String) m.get("name"),
        (String) m.get("storage_key"),
        (String) m.get("mime_type"),
        ((Number) m.get("size")).longValue(),
        (String) m.get("thumb_key"),
        (String) m.get("preview_key"),
        at,
        uploader);
  }

  /** JSON attendu d'une pièce jointe d'après sa ligne ({@code Presenter::attachment}). */
  public static String expectedJson(long id) {
    return AttachmentJson.write(AttachmentView.of(asRow(row(id)), ZoneId.of("Europe/Paris")));
  }

  /**
   * Pièce jointe avec auteur, commentaire, miniature et aperçu au choix (le compte root l'insère ;
   * l'objet est écrit séparément).
   */
  public static void attachmentBy(
      int id,
      int cardId,
      String name,
      String storageKey,
      Integer uploaderId,
      String thumbKey,
      String previewKey) {
    try (java.sql.Connection c = AttachmentDatabase.rootConnection();
        java.sql.PreparedStatement ps =
            c.prepareStatement(
                "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size,"
                    + " created_at, card_id, uploader_id, thumb_key, preview_key) VALUES (?, ?, ?,"
                    + " 'application/pdf', 6, '2026-12-01 10:00:00', ?, ?, ?, ?)")) {
      ps.setInt(1, id);
      ps.setString(2, name);
      ps.setString(3, storageKey);
      ps.setInt(4, cardId);
      ps.setObject(5, uploaderId);
      ps.setString(6, thumbKey);
      ps.setString(7, previewKey);
      ps.executeUpdate();
    } catch (java.sql.SQLException e) {
      throw new IllegalStateException("SQL de test en échec : " + e.getMessage(), e);
    }
  }

  /** Pièce jointe simple d'un auteur donné (nul : auteur supprimé). */
  public static void attachmentBy(int id, int cardId, String name, String key, Integer uploaderId) {
    attachmentBy(id, cardId, name, key, uploaderId, null, null);
  }

  /** Rattache la pièce jointe à un commentaire (créé par le compte root) ; rend son identifiant. */
  public static int commentOf(int attachmentId, int cardId, int authorId) {
    AttachmentDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.comment (content, created_at, card_id, author_id) VALUES"
                + " ('commentaire de test', '2026-12-01 10:00:00', "
                + cardId
                + ", "
                + authorId
                + ")"));
    long comment =
        AttachmentDatabase.count(
            "SELECT MAX(id) FROM taskora.comment WHERE card_id = ? AND author_id = ?",
            cardId,
            authorId);
    AttachmentDatabase.rootExecute(
        List.of(
            "UPDATE taskora.attachment SET comment_id = "
                + comment
                + " WHERE id = "
                + attachmentId));
    return (int) comment;
  }

  /** Couverture de la carte. */
  public static void setCover(int cardId, int attachmentId) {
    AttachmentDatabase.rootExecute(
        List.of(
            "UPDATE taskora.card SET cover_attachment_id = "
                + attachmentId
                + " WHERE id = "
                + cardId));
  }

  /** Couverture de la carte, ou nul. */
  public static Object cover(int cardId) {
    return AttachmentDatabase.query(
            "SELECT cover_attachment_id FROM taskora.card WHERE id = ?", cardId)
        .getFirst()
        .get("cover_attachment_id");
  }
}
