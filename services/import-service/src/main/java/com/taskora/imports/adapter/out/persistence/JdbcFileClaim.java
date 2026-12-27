package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.FileClaimPort;
import com.taskora.imports.domain.file.LeftFile;
import com.taskora.imports.domain.file.QueuePosition;
import com.taskora.imports.domain.file.QueuedFile;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Prises dans {@code import.file_claim} ; les heures sont celles de la base. */
public class JdbcFileClaim implements FileClaimPort {
  private static final String ROW = "(?, UTC_TIMESTAMP(3) + INTERVAL 120 SECOND, ?)";

  // Affectations évaluées de gauche à droite : claimed_until ne bouge que si owner vient d'être
  // repris.
  private static final String TAKE_OVER_EXPIRED =
      " ON DUPLICATE KEY UPDATE"
          + " owner = IF(claimed_until <= UTC_TIMESTAMP(3), VALUES(owner), owner),"
          + " claimed_until = IF(owner = VALUES(owner), VALUES(claimed_until), claimed_until)";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcFileClaim(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void deleteExpired() {
    jdbc.sql("DELETE FROM `import`.file_claim WHERE claimed_until <= UTC_TIMESTAMP(3)").update();
  }

  @Override
  public OptionalLong nextFree(long boardId, long afterId) {
    Optional<Long> id =
        jdbc.sql(
                "SELECT f.id FROM taskora.trello_import_file f"
                    + " LEFT JOIN `import`.file_claim c"
                    + " ON c.file_id = f.id AND c.claimed_until > UTC_TIMESTAMP(3)"
                    + " WHERE f.board_id = ? AND f.status = 'pending' AND f.id > ?"
                    + " AND c.file_id IS NULL ORDER BY f.id LIMIT 1")
            .params(boardId, afterId)
            .query((rs, row) -> rs.getLong(1))
            .optional();
    return id.isPresent() ? OptionalLong.of(id.get()) : OptionalLong.empty();
  }

  @Override
  public Optional<QueuedFile> claim(long boardId, long fileId, String owner) {
    jdbc.sql(
            "INSERT INTO `import`.file_claim (file_id, claimed_until, owner) VALUES "
                + ROW
                + TAKE_OVER_EXPIRED)
        .params(fileId, owner)
        .update();
    return jdbc.sql(
            "SELECT f.id, f.board_id, f.card_id, f.trello_id, f.url, f.name, f.bytes,"
                + " DATE_FORMAT(f.date, '%Y-%m-%d %H:%i:%s') AS wall_date, f.cover,"
                + " f.uploader_id, f.error FROM `import`.file_claim c"
                + " JOIN taskora.trello_import_file f ON f.id = c.file_id"
                + " WHERE c.file_id = ? AND c.owner = ? AND f.board_id = ?"
                + " AND f.status = 'pending'")
        .params(fileId, owner, boardId)
        .query(JdbcFileClaim::file)
        .optional();
  }

  @Override
  public List<QueuePosition> nextFreePage(long boardId, QueuePosition after, int limit) {
    return jdbc.sql(
            "SELECT f.card_id, f.id FROM taskora.trello_import_file f"
                + " LEFT JOIN `import`.file_claim c"
                + " ON c.file_id = f.id AND c.claimed_until > UTC_TIMESTAMP(3)"
                + " WHERE f.board_id = ? AND f.status <> 'done'"
                + " AND (f.card_id > ? OR (f.card_id = ? AND f.id > ?))"
                + " AND c.file_id IS NULL ORDER BY f.card_id, f.id LIMIT ?")
        .params(boardId, after.cardId(), after.cardId(), after.fileId(), limit)
        .query((rs, row) -> new QueuePosition(rs.getLong("card_id"), rs.getLong("id")))
        .list();
  }

  @Override
  public List<LeftFile> claimAll(long boardId, List<Long> fileIds, String owner) {
    List<Object> rows = new ArrayList<>();
    fileIds.forEach(id -> {
      rows.add(id);
      rows.add(owner);
    });
    jdbc.sql(
            "INSERT INTO `import`.file_claim (file_id, claimed_until, owner) VALUES "
                + String.join(", ", Collections.nCopies(fileIds.size(), ROW))
                + TAKE_OVER_EXPIRED)
        .params(rows)
        .update();
    List<Object> params = new ArrayList<>(fileIds);
    params.add(owner);
    params.add(boardId);
    return jdbc.sql(
            "SELECT f.id, f.card_id, f.name, f.url FROM `import`.file_claim c"
                + " JOIN taskora.trello_import_file f ON f.id = c.file_id WHERE c.file_id IN ("
                + Placeholders.list(fileIds.size())
                + ") AND c.owner = ? AND f.board_id = ? AND f.status <> 'done'"
                + " ORDER BY f.card_id, f.id")
        .params(params)
        .query((rs, row) ->
            new LeftFile(
                rs.getLong("id"), rs.getLong("card_id"), text(rs, "name"), text(rs, "url")))
        .list();
  }

  @Override
  public void releaseAll(List<Long> fileIds, String owner) {
    List<Object> params = new ArrayList<>(fileIds);
    params.add(owner);
    jdbc.sql(
            "DELETE FROM `import`.file_claim WHERE file_id IN ("
                + Placeholders.list(fileIds.size())
                + ") AND owner = ?")
        .params(params)
        .update();
  }

  @Override
  public boolean release(long fileId, String owner) {
    return jdbc.sql("DELETE FROM `import`.file_claim WHERE file_id = ? AND owner = ?")
            .params(fileId, owner)
            .update()
        == 1;
  }

  private static QueuedFile file(ResultSet rs, int row) throws SQLException {
    long uploader = rs.getLong("uploader_id");
    Long uploaderId = rs.wasNull() ? null : uploader;
    return new QueuedFile(
        rs.getLong("id"),
        rs.getLong("board_id"),
        rs.getLong("card_id"),
        text(rs, "trello_id"),
        text(rs, "url"),
        text(rs, "name"),
        rs.getLong("bytes"),
        text(rs, "wall_date"),
        rs.getBoolean("cover"),
        uploaderId,
        rs.getString("error"));
  }

  private static String text(ResultSet rs, String column) throws SQLException {
    return Objects.requireNonNullElse(rs.getString(column), "");
  }
}
