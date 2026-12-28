package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.FileClaimPort;
import com.taskora.imports.domain.file.LeftFile;
import com.taskora.imports.domain.file.QueuePosition;
import com.taskora.imports.domain.file.QueuedFile;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Prises dans {@code import.file_claim} ; les heures sont celles de la base.
 *
 * <p>Verrous : la fin d'un transfert verrouille la prise puis la ligne de la file. Une page est
 * donc prise sans lire la file, et prises et libérations se font une par une, par clé primaire, en
 * identifiants croissants. Hors transaction, l'instruction d'une prise ne retient aucune autre
 * prise ; dans la transaction qui retire une page, les prises sont rendues dans ce même ordre.
 */
public class JdbcFileClaim implements FileClaimPort {
  // Affectations évaluées de gauche à droite : claimed_until ne bouge que si owner vient d'être
  // repris.
  private static final String TAKE =
      "INSERT INTO `import`.file_claim (file_id, claimed_until, owner)"
          + " VALUES (?, UTC_TIMESTAMP(3) + INTERVAL 120 SECOND, ?)"
          + " ON DUPLICATE KEY UPDATE"
          + " owner = IF(claimed_until <= UTC_TIMESTAMP(3), VALUES(owner), owner),"
          + " claimed_until = IF(owner = VALUES(owner), VALUES(claimed_until), claimed_until)";

  private static final String RELEASE =
      "DELETE FROM `import`.file_claim WHERE file_id = ? AND owner = ?";

  private final JdbcClient jdbc;
  private final JdbcOperations batches;

  /**
   * Crée l'adaptateur.
   *
   * @param operations accès JDBC
   */
  public JdbcFileClaim(JdbcOperations operations) {
    this.jdbc = JdbcClient.create(operations);
    this.batches = operations;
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
    take(fileId, owner);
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
    // Pas de batchUpdate : le pilote peut grouper les lignes en une instruction, qui les retient
    // toutes.
    ascending(fileIds).forEach(id -> take(id, owner));
    return jdbc.sql(
            "SELECT f.id, f.card_id, f.name, f.url FROM `import`.file_claim c"
                + " JOIN taskora.trello_import_file f ON f.id = c.file_id WHERE c.file_id IN (:ids)"
                + " AND c.owner = :owner AND f.board_id = :boardId AND f.status <> 'done'"
                + " ORDER BY f.card_id, f.id")
        .param("ids", fileIds)
        .param("owner", owner)
        .param("boardId", boardId)
        .query((rs, row) ->
            new LeftFile(
                rs.getLong("id"), rs.getLong("card_id"), text(rs, "name"), text(rs, "url")))
        .list();
  }

  @Override
  public void releaseAll(List<Long> fileIds, String owner) {
    // Un IN sur la clé primaire peut parcourir toute la table, et donc les prises des autres. En
    // lot, un DELETE reste une instruction par ligne (useBulkStmts est désactivé par défaut).
    batches.batchUpdate(RELEASE, ascending(fileIds).map(id -> new Object[] {id, owner}).toList());
  }

  @Override
  public boolean release(long fileId, String owner) {
    return jdbc.sql(RELEASE).params(fileId, owner).update() == 1;
  }

  private void take(long fileId, String owner) {
    jdbc.sql(TAKE).params(fileId, owner).update();
  }

  private static Stream<Long> ascending(List<Long> fileIds) {
    return fileIds.stream().sorted().distinct();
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
