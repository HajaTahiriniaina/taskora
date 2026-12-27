package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.TrelloImportFilePort;
import com.taskora.imports.domain.file.FileCounts;
import com.taskora.imports.domain.file.FileFailure;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** File {@code taskora.trello_import_file} : seuls status, error et attachment_id sont écrits. */
public class JdbcTrelloImportFile implements TrelloImportFilePort {
  /** Violation de clé étrangère sur une ligne écrite. */
  private static final int MISSING_REFERENCE = 1452;

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc client JDBC
   */
  public JdbcTrelloImportFile(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public FileCounts counts(long boardId) {
    Map<String, Long> count = new HashMap<>();
    AtomicLong pendingBytes = new AtomicLong();
    AtomicLong total = new AtomicLong();
    jdbc.sql(
            "SELECT status, COUNT(*) AS n, SUM(bytes) AS b FROM taskora.trello_import_file"
                + " WHERE board_id = ? GROUP BY status")
        .param(boardId)
        .query(rs -> {
          String status = Objects.requireNonNullElse(rs.getString("status"), "");
          long n = rs.getLong("n");
          count.put(status, n);
          total.addAndGet(n);
          if ("pending".equals(status)) {
            pendingBytes.set(rs.getLong("b"));
          }
        });
    return new FileCounts(
        count.getOrDefault("pending", 0L),
        count.getOrDefault("done", 0L),
        count.getOrDefault("failed", 0L),
        total.get(),
        pendingBytes.get());
  }

  @Override
  public List<FileFailure> failures(long boardId, int limit) {
    return jdbc.sql(
            "SELECT id, name, error, card_id FROM taskora.trello_import_file"
                + " WHERE board_id = ? AND status = 'failed' ORDER BY id LIMIT ?")
        .params(boardId, limit)
        .query((rs, row) ->
            new FileFailure(
                rs.getLong("id"),
                Objects.requireNonNullElse(rs.getString("name"), ""),
                rs.getString("error"),
                rs.getLong("card_id")))
        .list();
  }

  @Override
  public void retry(long boardId, int limit) {
    jdbc.sql(
            "UPDATE taskora.trello_import_file SET status = 'pending', error = NULL"
                + " WHERE board_id = ? AND status = 'failed' ORDER BY id LIMIT ?")
        .params(boardId, limit)
        .update();
  }

  @Override
  public void deleteAbandoned(long boardId, List<Long> fileIds, String owner) {
    List<Object> params = new ArrayList<>();
    params.add(boardId);
    params.add(owner);
    params.addAll(fileIds);
    jdbc.sql(
            "DELETE FROM taskora.trello_import_file WHERE board_id = ? AND status <> 'done'"
                + " AND id IN (SELECT file_id FROM `import`.file_claim WHERE owner = ?"
                + " AND file_id IN ("
                + Placeholders.list(fileIds.size())
                + "))")
        .params(params)
        .update();
  }

  @Override
  public boolean markDone(long boardId, long fileId, long attachmentId) {
    try {
      return jdbc.sql(
                  "UPDATE taskora.trello_import_file"
                      + " SET status = 'done', error = NULL, attachment_id = ?"
                      + " WHERE board_id = ? AND id = ? AND status = 'pending'")
              .params(attachmentId, boardId, fileId)
              .update()
          == 1;
    } catch (DataIntegrityViolationException e) {
      if (!(e.getMostSpecificCause() instanceof SQLException sql)
          || sql.getErrorCode() != MISSING_REFERENCE) {
        throw e;
      }
      // Pièce jointe supprimée entre-temps : l'état qu'aurait donné ON DELETE SET NULL.
      return jdbc.sql(
                  "UPDATE taskora.trello_import_file"
                      + " SET status = 'done', error = NULL, attachment_id = NULL"
                      + " WHERE board_id = ? AND id = ? AND status = 'pending'")
              .params(boardId, fileId)
              .update()
          == 1;
    }
  }

  @Override
  public boolean markFailed(long boardId, long fileId, String error) {
    return jdbc.sql(
                "UPDATE taskora.trello_import_file SET status = 'failed', error = ?"
                    + " WHERE board_id = ? AND id = ? AND status = 'pending'")
            .params(error, boardId, fileId)
            .update()
        == 1;
  }

  @Override
  public void markDelayed(long boardId, long fileId, String error) {
    jdbc.sql(
            "UPDATE taskora.trello_import_file SET error = ?"
                + " WHERE board_id = ? AND id = ? AND status = 'pending'")
        .params(error, boardId, fileId)
        .update();
  }
}
