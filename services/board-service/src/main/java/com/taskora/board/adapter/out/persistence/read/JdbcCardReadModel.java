package com.taskora.board.adapter.out.persistence.read;

import com.taskora.board.adapter.out.persistence.AttachmentRows;
import com.taskora.board.adapter.out.persistence.LegacyClock;
import com.taskora.board.adapter.out.persistence.SqlRows;
import com.taskora.board.application.port.in.ActorView;
import com.taskora.board.application.port.in.AttachmentView;
import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.CardView;
import com.taskora.board.application.port.in.ChecklistItemView;
import com.taskora.board.application.port.in.CommentView;
import com.taskora.board.application.port.in.UserView;
import com.taskora.board.application.port.out.BoardCopyReadPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.domain.model.BoardId;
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
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Modèle de lecture des cartes (B-ADR-8, B-ADR-14 point 4) : hydratation par lots, un nombre
 * <b>constant</b> de requêtes ({@code IN (…)} groupés, aucune requête par carte), relue à chaque
 * appel (R9). {@code cards} : 5 requêtes ; {@code detail} et {@code openCards} : 7. Champs et
 * ordres du contrat (R8) ; dates de Paris par {@link LegacyClock}, échéance en UTC (E31).
 */
public class JdbcCardReadModel implements CardReadModelPort, BoardCopyReadPort {
  private static final int COMMENTS = 0;
  private static final int ATTACHMENTS = 1;
  private static final int CHECKLIST_TOTAL = 2;
  private static final int CHECKLIST_DONE = 3;

  /** Forfait par ligne lue (titres, dates, auteurs, objets Java), en octets. */
  private static final int ROW_WEIGHT = 512;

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
    Scope scope = Scope.of(raw);
    List<CardRow> rows = rows(scope, false);
    Map<Integer, List<UserView>> assignees = assignees(scope);
    Map<Integer, List<Integer>> labels = labels(scope);
    Map<Integer, Map<Integer, @Nullable String>> values = customValues(scope);
    Map<Integer, int[]> counts = counts(scope);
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
    return details(Scope.of(List.of(card.value()))).stream().findFirst();
  }

  @Override
  public List<CardDetailView> openCards(BoardId board) {
    return details(Scope.openCardsOf(board));
  }

  @Override
  public long weight(BoardId board) {
    Scope scope = Scope.openCardsOf(board);
    return jdbc.sql(
            "SELECT COALESCE(SUM(w.bytes), 0) FROM ("
                + weightOf("card", "id", "description", scope)
                + " UNION ALL "
                + weightOf("comment", "card_id", "content", scope)
                + " UNION ALL "
                + weightOf("checklist_item", "card_id", "content", scope)
                + " UNION ALL "
                + weightOf("custom_field_value", "card_id", "value", scope)
                + " UNION ALL "
                + weightOf("attachment", "card_id", "name", scope)
                + ") w")
        .param(scope.name(), scope.value())
        .query(Long.class)
        .single();
  }

  private static String weightOf(String table, String cardColumn, String text, Scope scope) {
    return "SELECT SUM("
        + ROW_WEIGHT
        + " + COALESCE(OCTET_LENGTH("
        + text
        + "), 0)) AS bytes FROM "
        + table
        + " WHERE "
        + scope.restrict(cardColumn);
  }

  /** Fiches d'une portée (7 requêtes), dans l'ordre des listes puis des positions. */
  private List<CardDetailView> details(Scope scope) {
    List<CardRow> rows = rows(scope, true);
    if (rows.isEmpty()) {
      return List.of();
    }
    Map<Integer, List<UserView>> assignees = assignees(scope);
    Map<Integer, List<Integer>> labels = labels(scope);
    Map<Integer, Map<Integer, @Nullable String>> values = customValues(scope);
    Map<Integer, List<CommentView>> comments = comments(scope);
    Map<Integer, List<ChecklistItemView>> checklists = checklists(scope);
    Map<Integer, List<AttachmentView>> attachments = attachments(scope);
    List<CardDetailView> out = new ArrayList<>(rows.size());
    for (CardRow row : rows) {
      int id = row.id();
      out.add(
          row.detail(
              labels.getOrDefault(id, List.of()),
              assignees.getOrDefault(id, List.of()),
              values.getOrDefault(id, Map.of()),
              comments.getOrDefault(id, List.of()),
              checklists.getOrDefault(id, List.of()),
              attachments.getOrDefault(id, List.of())));
    }
    return out;
  }

  // ------------------------------------------------------------------ requêtes groupées

  private List<CardRow> rows(Scope scope, boolean detail) {
    String sql =
        CARD_COLUMNS
            + (detail
                ? DETAIL_COLUMNS
                : ", l.title AS list_title, l.archived_at AS list_archived_at")
            + CARD_FROM
            + (detail ? DETAIL_FROM : "")
            + " WHERE "
            + scope.restrict("c.id")
            + (detail ? " ORDER BY l.position, l.id, c.position, c.id" : "");
    return jdbc.sql(sql)
        .param(scope.name(), scope.value())
        .query((rs, n) -> cardRow(rs, detail))
        .list();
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

  private Map<Integer, List<UserView>> assignees(Scope scope) {
    Map<Integer, List<UserView>> out = new HashMap<>();
    jdbc.sql(
            "SELECT ca.card_id, "
                + USER_COLUMNS
                + " FROM card_assignee ca JOIN `user` u ON u.id = ca.user_id"
                + " WHERE "
                + scope.restrict("ca.card_id")
                + " ORDER BY ca.card_id, u.id")
        .param(scope.name(), scope.value())
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new ArrayList<>()).add(user(rs));
        });
    return out;
  }

  private Map<Integer, List<Integer>> labels(Scope scope) {
    Map<Integer, List<Integer>> out = new HashMap<>();
    jdbc.sql(
            "SELECT card_id, label_id FROM card_label WHERE "
                + scope.restrict("card_id")
                + " ORDER BY card_id, label_id")
        .param(scope.name(), scope.value())
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new ArrayList<>())
              .add(rs.getInt("label_id"));
        });
    return out;
  }

  private Map<Integer, Map<Integer, @Nullable String>> customValues(Scope scope) {
    Map<Integer, Map<Integer, @Nullable String>> out = new HashMap<>();
    jdbc.sql(
            "SELECT card_id, field_id, value FROM custom_field_value"
                + " WHERE "
                + scope.restrict("card_id")
                + " ORDER BY id")
        .param(scope.name(), scope.value())
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new LinkedHashMap<>())
              .put(rs.getInt("field_id"), rs.getString("value"));
        });
    return out;
  }

  /** Compteurs groupés : une seule requête pour les quatre (commentaires, pièces, checklist). */
  private Map<Integer, int[]> counts(Scope scope) {
    Map<Integer, int[]> out = new HashMap<>();
    String cards = scope.restrict("card_id");
    jdbc.sql(
            "SELECT card_id, 0 AS k, COUNT(*) AS n FROM comment WHERE "
                + cards
                + " GROUP BY card_id UNION ALL SELECT card_id, 1, COUNT(*) FROM attachment WHERE "
                + cards
                + " GROUP BY card_id"
                + " UNION ALL SELECT card_id, 2, COUNT(*) FROM checklist_item WHERE "
                + cards
                + " GROUP BY card_id"
                + " UNION ALL SELECT card_id, 3, COUNT(*) FROM checklist_item WHERE "
                + cards
                + " AND done <> 0 GROUP BY card_id")
        .param(scope.name(), scope.value())
        .query(rs -> {
          int[] slots = out.computeIfAbsent(rs.getInt("card_id"), key -> new int[4]);
          slots[rs.getInt("k")] = rs.getInt("n");
        });
    return out;
  }

  private Map<Integer, List<CommentView>> comments(Scope scope) {
    Map<Integer, List<CommentView>> out = new HashMap<>();
    jdbc.sql(
            "SELECT cm.card_id, cm.id, cm.content, cm.created_at, cm.external_author, "
                + USER_COLUMNS
                + " FROM comment cm LEFT JOIN `user` u ON u.id = cm.author_id WHERE "
                + scope.restrict("cm.card_id")
                + " ORDER BY cm.card_id, cm.created_at DESC, cm.id ASC")
        .param(scope.name(), scope.value())
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new ArrayList<>()).add(comment(rs));
        });
    return out;
  }

  private CommentView comment(ResultSet rs) throws SQLException {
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
  }

  private Map<Integer, List<ChecklistItemView>> checklists(Scope scope) {
    Map<Integer, List<ChecklistItemView>> out = new HashMap<>();
    jdbc.sql(
            "SELECT card_id, id, content, done, position FROM checklist_item WHERE "
                + scope.restrict("card_id")
                + " ORDER BY card_id, position, id")
        .param(scope.name(), scope.value())
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new ArrayList<>())
              .add(
                  new ChecklistItemView(
                      rs.getInt("id"),
                      SqlRows.text(rs, "content"),
                      rs.getBoolean("done"),
                      rs.getInt("position")));
        });
    return out;
  }

  private Map<Integer, List<AttachmentView>> attachments(Scope scope) {
    Map<Integer, List<AttachmentView>> out = new HashMap<>();
    jdbc.sql(
            "SELECT a.card_id, a.id, a.name, a.storage_key, a.mime_type, a.size, a.thumb_key,"
                + " a.comment_id, a.created_at, "
                + USER_COLUMNS
                + " FROM attachment a LEFT JOIN `user` u ON u.id = a.uploader_id WHERE "
                + scope.restrict("a.card_id")
                + " ORDER BY a.card_id, a.created_at DESC, a.id DESC")
        .param(scope.name(), scope.value())
        .query(rs -> {
          out.computeIfAbsent(rs.getInt("card_id"), k -> new ArrayList<>()).add(attachment(rs));
        });
    return out;
  }

  private AttachmentView attachment(ResultSet rs) throws SQLException {
    String name = SqlRows.text(rs, "name");
    String key = SqlRows.text(rs, "storage_key");
    String thumb = rs.getString("thumb_key");
    int size = rs.getInt("size");
    boolean sizeNull = rs.wasNull();
    int commentId = rs.getInt("comment_id");
    boolean commentNull = rs.wasNull();
    return new AttachmentView(
        rs.getInt("id"),
        name,
        "/uploads/" + key,
        rs.getString("mime_type"),
        sizeNull ? null : size,
        AttachmentRows.isImageKey(key),
        thumb == null || thumb.isEmpty() || "0".equals(thumb) ? null : "/uploads/" + thumb,
        AttachmentRows.ext(name, key),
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
   * Cartes lues : des identifiants donnés, ou les cartes ouvertes des listes ouvertes d'un tableau.
   * Les deux passent par les mêmes requêtes et les mêmes lignes, donc donnent les mêmes fiches.
   */
  private record Scope(String cards, String name, Object value) {
    static Scope of(List<Integer> ids) {
      return new Scope("(:ids)", "ids", ids);
    }

    static Scope openCardsOf(BoardId board) {
      return new Scope(
          "(SELECT oc.id FROM card oc JOIN board_list ol ON ol.id = oc.list_id"
              + " WHERE ol.board_id = :board AND ol.archived_at IS NULL AND ol.deleted_at IS NULL"
              + " AND oc.archived_at IS NULL AND oc.deleted_at IS NULL)",
          "board",
          board.value());
    }

    /** Condition sur une colonne qui porte l'identifiant de la carte. */
    String restrict(String column) {
      return column + " IN " + cards;
    }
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

    CardDetailView detail(
        List<Integer> labelIds,
        List<UserView> assignees,
        Map<Integer, @Nullable String> customValues,
        List<CommentView> comments,
        List<ChecklistItemView> checklist,
        List<AttachmentView> attachments) {
      int done = (int) checklist.stream().filter(ChecklistItemView::done).count();
      CardView view =
          card(
              labelIds,
              assignees,
              comments.size(),
              attachments.size(),
              checklist.size(),
              done,
              customValues);
      return new CardDetailView(
          view, listTitle, listArchived, creator, comments, checklist, attachments);
    }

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
