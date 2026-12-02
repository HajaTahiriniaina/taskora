package com.taskora.board.adapter.out.persistence.read;

import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.SqlRows;
import com.taskora.board.application.port.in.ActorView;
import com.taskora.board.application.port.in.AttachmentView;
import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.CardView;
import com.taskora.board.application.port.in.ChecklistItemView;
import com.taskora.board.application.port.in.CommentView;
import com.taskora.board.application.port.in.UserView;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.domain.model.CardId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Modèle de lecture des cartes (B-ADR-8, B-ADR-14 point 4) : hydratation par lots, un nombre
 * <b>constant</b> de requêtes ({@code IN (…)} groupés, aucune requête par carte), relue à chaque
 * appel (R9). {@code cards} : 5 requêtes ; {@code detail} : 7. Champs et ordres du contrat (R8) ;
 * dates de Paris par {@link LegacyClock}, échéance en UTC (E31).
 */
public class JdbcCardReadModel implements CardReadModelPort {
  private static final int COMMENTS = 0;
  private static final int ATTACHMENTS = 1;
  private static final int CHECKLIST_TOTAL = 2;
  private static final int CHECKLIST_DONE = 3;

  private static final String CARD_COLUMNS =
      "SELECT c.id, c.list_id, c.number, c.title, c.description, c.position, c.due_date,"
          + " c.completed, c.archived_at, c.cover, c.cover_attachment_id,"
          + " ca.thumb_key AS cover_thumb, ca.storage_key AS cover_key, c.priority, c.created_at";

  private static final String DETAIL_COLUMNS =
      ", l.title AS list_title, l.archived_at AS list_archived_at, cu.id AS creator_id,"
          + " cu.name AS creator_name, cu.email AS creator_email,"
          + " cu.avatar_color AS creator_color";

  private static final String CARD_FROM =
      " FROM card c JOIN board_list l ON l.id = c.list_id"
          + " LEFT JOIN attachment ca ON ca.id = c.cover_attachment_id";

  private static final String DETAIL_FROM = " LEFT JOIN `user` cu ON cu.id = c.created_by_id";

  private static final String USER_COLUMNS =
      "u.id AS uid, u.name AS uname, u.email AS uemail, u.avatar_color AS ucolor";

  /** {@code Attachment::isImage} : {@code preg_match('/\.(png|jpg|gif|webp)$/')}. */
  private static final Pattern IMAGE_KEY = Pattern.compile("\\.(png|jpg|gif|webp)\\n?\\z");

  private final JdbcClient jdbc;
  private final LegacyClock clock;

  public JdbcCardReadModel(JdbcClient jdbc, LegacyClock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public List<CardView> cards(List<CardId> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    List<Integer> raw = ids.stream().map(CardId::value).distinct().toList();
    List<CardRow> rows = rows(raw, false);
    Map<Integer, List<UserView>> assignees = assignees(raw);
    Map<Integer, List<Integer>> labels = labels(raw);
    Map<Integer, Map<Integer, @Nullable String>> values = customValues(raw);
    Map<Integer, int[]> counts = counts(raw);
    Map<Integer, CardView> byId = new HashMap<>();
    for (CardRow row : rows) {
      int[] c = counts.getOrDefault(row.id(), new int[4]);
      byId.put(
          row.id(),
          row.card(
              labels.getOrDefault(row.id(), List.of()),
              assignees.getOrDefault(row.id(), List.of()),
              c[COMMENTS],
              c[ATTACHMENTS],
              c[CHECKLIST_TOTAL],
              c[CHECKLIST_DONE],
              values.getOrDefault(row.id(), Map.of())));
    }
    List<CardView> out = new ArrayList<>(ids.size());
    for (CardId id : ids) {
      CardView card = byId.get(id.value());
      if (card != null) {
        out.add(card);
      }
    }
    return out;
  }

  @Override
  public Optional<CardDetailView> detail(CardId card) {
    List<Integer> one = List.of(card.value());
    List<CardRow> rows = rows(one, true);
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    CardRow row = rows.getFirst();
    List<UserView> assignees = assignees(one).getOrDefault(card.value(), List.of());
    List<Integer> labels = labels(one).getOrDefault(card.value(), List.of());
    Map<Integer, @Nullable String> values = customValues(one).getOrDefault(card.value(), Map.of());
    List<CommentView> comments = comments(card.value());
    List<ChecklistItemView> checklist = checklist(card.value());
    List<AttachmentView> attachments = attachments(card.value());
    int done = (int) checklist.stream().filter(ChecklistItemView::done).count();
    CardView view =
        row.card(
            labels, assignees, comments.size(), attachments.size(), checklist.size(), done, values);
    return Optional.of(
        new CardDetailView(
            view,
            row.listTitle(),
            row.listArchived(),
            row.creator(),
            comments,
            checklist,
            attachments));
  }

  // ------------------------------------------------------------------ requêtes groupées

  private List<CardRow> rows(List<Integer> ids, boolean detail) {
    String sql =
        CARD_COLUMNS
            + (detail
                ? DETAIL_COLUMNS
                : ", l.title AS list_title, l.archived_at AS list_archived_at")
            + CARD_FROM
            + (detail ? DETAIL_FROM : "")
            + " WHERE c.id IN (:ids)";
    return jdbc.sql(sql).param("ids", ids).query((rs, n) -> cardRow(rs, detail)).list();
  }

  private CardRow cardRow(ResultSet rs, boolean detail) throws SQLException {
    String thumb = rs.getString("cover_thumb");
    String key = rs.getString("cover_key");
    // coverImage = '/uploads/' . ($ca->getThumbKey() ?? $ca->getStorageKey()) : l'opérateur ?? ne
    // teste que null, une miniature vide est donc conservée telle quelle.
    String coverImage = key == null ? null : "/uploads/" + (thumb != null ? thumb : key);
    int coverId = rs.getInt("cover_attachment_id");
    boolean noCoverId = rs.wasNull();
    LocalDateTime due = rs.getObject("due_date", LocalDateTime.class);
    LocalDateTime archived = rs.getObject("archived_at", LocalDateTime.class);
    LocalDateTime listArchived = rs.getObject("list_archived_at", LocalDateTime.class);
    UserView creator = null;
    if (detail) {
      int creatorId = rs.getInt("creator_id");
      if (!rs.wasNull()) {
        creator =
            new UserView(
                creatorId,
                SqlRows.text(rs, "creator_name"),
                SqlRows.text(rs, "creator_email"),
                SqlRows.text(rs, "creator_color"));
      }
    }
    return new CardRow(
        rs.getInt("id"),
        rs.getInt("list_id"),
        rs.getInt("number"),
        SqlRows.text(rs, "title"),
        rs.getString("description"),
        rs.getInt("position"),
        due == null ? null : LegacyClock.fromUtcWall(due),
        rs.getBoolean("completed"),
        archived == null ? null : clock.fromWall(archived),
        rs.getString("cover"),
        coverImage,
        noCoverId ? null : coverId,
        SqlRows.text(rs, "priority"),
        clock.fromWall(SqlRows.wall(rs, "created_at")),
        SqlRows.text(rs, "list_title"),
        listArchived != null,
        creator);
  }

  private Map<Integer, List<UserView>> assignees(List<Integer> ids) {
    Map<Integer, List<UserView>> out = new HashMap<>();
    jdbc.sql(
            "SELECT ca.card_id, "
                + USER_COLUMNS
                + " FROM card_assignee ca JOIN `user` u ON u.id = ca.user_id"
                + " WHERE ca.card_id IN (:ids) ORDER BY ca.card_id, u.id")
        .param("ids", ids)
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new ArrayList<>()).add(user(rs));
        });
    return out;
  }

  private Map<Integer, List<Integer>> labels(List<Integer> ids) {
    Map<Integer, List<Integer>> out = new HashMap<>();
    jdbc.sql(
            "SELECT card_id, label_id FROM card_label WHERE card_id IN (:ids)"
                + " ORDER BY card_id, label_id")
        .param("ids", ids)
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new ArrayList<>())
              .add(rs.getInt("label_id"));
        });
    return out;
  }

  private Map<Integer, Map<Integer, @Nullable String>> customValues(List<Integer> ids) {
    Map<Integer, Map<Integer, @Nullable String>> out = new HashMap<>();
    jdbc.sql(
            "SELECT card_id, field_id, value FROM custom_field_value"
                + " WHERE card_id IN (:ids) ORDER BY id")
        .param("ids", ids)
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new LinkedHashMap<>())
              .put(rs.getInt("field_id"), rs.getString("value"));
        });
    return out;
  }

  /** Compteurs groupés : une seule requête pour les quatre (commentaires, pièces, checklist). */
  private Map<Integer, int[]> counts(List<Integer> ids) {
    Map<Integer, int[]> out = new HashMap<>();
    jdbc.sql(
            "SELECT card_id, 0 AS k, COUNT(*) AS n FROM comment WHERE card_id IN (:ids)"
                + " GROUP BY card_id"
                + " UNION ALL SELECT card_id, 1, COUNT(*) FROM attachment WHERE card_id IN (:ids)"
                + " GROUP BY card_id"
                + " UNION ALL SELECT card_id, 2, COUNT(*) FROM checklist_item"
                + " WHERE card_id IN (:ids) GROUP BY card_id"
                + " UNION ALL SELECT card_id, 3, COUNT(*) FROM checklist_item"
                + " WHERE card_id IN (:ids) AND done <> 0 GROUP BY card_id")
        .param("ids", ids)
        .query(rs -> {
          int[] slots = out.computeIfAbsent(rs.getInt("card_id"), k -> new int[4]);
          slots[rs.getInt("k")] = rs.getInt("n");
        });
    return out;
  }

  private List<CommentView> comments(int card) {
    return jdbc.sql(
            "SELECT cm.id, cm.content, cm.created_at, cm.external_author, "
                + USER_COLUMNS
                + " FROM comment cm LEFT JOIN `user` u ON u.id = cm.author_id"
                + " WHERE cm.card_id = ? ORDER BY cm.created_at DESC, cm.id DESC")
        .param(card)
        .query((rs, n) -> {
          String external = rs.getString("external_author");
          ActorView author;
          if (external != null && !external.isEmpty() && !"0".equals(external)) {
            author = ActorView.external(external);
          } else {
            UserView user = optionalUser(rs);
            author = user == null ? null : ActorView.of(user);
          }
          return new CommentView(
              rs.getInt("id"),
              SqlRows.text(rs, "content"),
              author,
              clock.fromWall(SqlRows.wall(rs, "created_at")));
        })
        .list();
  }

  private List<ChecklistItemView> checklist(int card) {
    return jdbc.sql(
            "SELECT id, content, done, position FROM checklist_item"
                + " WHERE card_id = ? ORDER BY position, id")
        .param(card)
        .query((rs, n) ->
            new ChecklistItemView(
                rs.getInt("id"),
                SqlRows.text(rs, "content"),
                rs.getBoolean("done"),
                rs.getInt("position")))
        .list();
  }

  private List<AttachmentView> attachments(int card) {
    return jdbc.sql(
            "SELECT a.id, a.name, a.storage_key, a.mime_type, a.size, a.thumb_key, a.comment_id,"
                + " a.created_at, "
                + USER_COLUMNS
                + " FROM attachment a LEFT JOIN `user` u ON u.id = a.uploader_id"
                + " WHERE a.card_id = ? ORDER BY a.created_at DESC, a.id DESC")
        .param(card)
        .query((rs, n) -> attachment(rs))
        .list();
  }

  private AttachmentView attachment(ResultSet rs) throws SQLException {
    String name = SqlRows.text(rs, "name");
    String key = SqlRows.text(rs, "storage_key");
    String thumb = rs.getString("thumb_key");
    int size = rs.getInt("size");
    boolean sizeNull = rs.wasNull();
    int commentId = rs.getInt("comment_id");
    boolean commentNull = rs.wasNull();
    String ext = extension(name);
    return new AttachmentView(
        rs.getInt("id"),
        name,
        "/uploads/" + key,
        rs.getString("mime_type"),
        sizeNull ? null : size,
        IMAGE_KEY.matcher(key).find(),
        thumb == null || thumb.isEmpty() || "0".equals(thumb) ? null : "/uploads/" + thumb,
        ext.isEmpty() || "0".equals(ext) ? extension(key) : ext,
        commentNull ? null : commentId,
        optionalUser(rs),
        clock.fromWall(SqlRows.wall(rs, "created_at")));
  }

  // ------------------------------------------------------------------ aides

  private static UserView user(ResultSet rs) throws SQLException {
    return new UserView(
        rs.getInt("uid"),
        SqlRows.text(rs, "uname"),
        SqlRows.text(rs, "uemail"),
        SqlRows.text(rs, "ucolor"));
  }

  /** Utilisateur d'une jointure externe : {@code null} si le compte n'existe plus. */
  private static @Nullable UserView optionalUser(ResultSet rs) throws SQLException {
    rs.getInt("uid");
    return rs.wasNull() ? null : user(rs);
  }

  /**
   * {@code strtolower(pathinfo($name, PATHINFO_EXTENSION))} : texte après le dernier point du nom
   * de base, minuscules ASCII seulement (PHP 8).
   */
  static String extension(String name) {
    int slash = name.lastIndexOf('/');
    String base = name.substring(slash + 1);
    int dot = base.lastIndexOf('.');
    if (dot < 0) {
      return "";
    }
    StringBuilder out = new StringBuilder(base.length() - dot - 1);
    for (int i = dot + 1; i < base.length(); i++) {
      char c = base.charAt(i);
      out.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
    }
    return out.toString();
  }

  /**
   * Ligne de {@code card} avec sa liste, son éventuelle couverture et, pour la fiche, son créateur.
   */
  private record CardRow(
      int id,
      int listId,
      int number,
      String title,
      @Nullable String description,
      int position,
      @Nullable OffsetDateTime dueDate,
      boolean completed,
      @Nullable OffsetDateTime archivedAt,
      @Nullable String cover,
      @Nullable String coverImage,
      @Nullable Integer coverAttachmentId,
      String priority,
      OffsetDateTime createdAt,
      String listTitle,
      boolean listArchived,
      @Nullable UserView creator) {

    CardView card(
        List<Integer> labelIds,
        List<UserView> assignees,
        int commentCount,
        int attachmentCount,
        int checklistTotal,
        int checklistDone,
        Map<Integer, @Nullable String> customValues) {
      return new CardView(
          id,
          listId,
          number,
          title,
          description,
          position,
          dueDate,
          completed,
          archivedAt,
          cover,
          coverImage,
          coverAttachmentId,
          priority,
          labelIds,
          assignees,
          commentCount,
          attachmentCount,
          checklistTotal,
          checklistDone,
          customValues,
          createdAt);
    }
  }
}
