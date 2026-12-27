package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.ImportReceiptPort;
import com.taskora.attachment.domain.model.ImportTarget;
import com.taskora.attachment.domain.model.ImportedFile;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reçus dans {@code attachment.import_file_receipt}. */
public class JdbcImportReceipt implements ImportReceiptPort {
  private static final String SELECT =
      "SELECT board_id, card_id, trello_id, attachment_id, storage_key, image"
          + " FROM attachment.import_file_receipt WHERE file_id = ?";

  private final JdbcClient jdbc;

  /**
   * Crée l'adaptateur.
   *
   * @param jdbc accès JDBC
   */
  public JdbcImportReceipt(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Receipt> find(int fileId) {
    return read(SELECT, fileId);
  }

  @Override
  public Optional<Receipt> findLocked(int fileId) {
    return read(SELECT + " LOCK IN SHARE MODE", fileId);
  }

  private Optional<Receipt> read(String sql, int fileId) {
    return jdbc.sql(sql)
        .param(fileId)
        .query((rs, n) ->
            new Receipt(
                new ImportTarget(
                    fileId,
                    rs.getInt("board_id"),
                    rs.getInt("card_id"),
                    Objects.requireNonNullElse(rs.getString("trello_id"), "")),
                new ImportedFile(
                    rs.getInt("attachment_id"),
                    Objects.requireNonNullElse(rs.getString("storage_key"), ""),
                    rs.getBoolean("image"))))
        .optional();
  }

  @Override
  public boolean insert(ImportTarget target, String key, boolean image) {
    try {
      jdbc.sql(
              "INSERT INTO attachment.import_file_receipt (file_id, board_id, card_id, trello_id,"
                  + " storage_key, image, created_at) VALUES (?, ?, ?, ?, ?, ?,"
                  + " UTC_TIMESTAMP(6))")
          .param(target.fileId())
          .param(target.boardId())
          .param(target.cardId())
          .param(target.trelloId())
          .param(key)
          .param(image)
          .update();
      return true;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  @Override
  public void complete(int fileId, int attachmentId) {
    jdbc.sql("UPDATE attachment.import_file_receipt SET attachment_id = ? WHERE file_id = ?")
        .param(attachmentId)
        .param(fileId)
        .update();
  }
}
