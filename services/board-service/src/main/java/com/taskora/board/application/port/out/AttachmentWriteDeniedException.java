package com.taskora.board.application.port.out;

import java.io.Serial;

/**
 * Droit {@code INSERT} sur {@code taskora.attachment} absent (MariaDB 1142, {@code
 * BOARD_GRANT_COMMENT_FILES=off}) : SC-COMMENT-022.
 */
public class AttachmentWriteDeniedException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param cause erreur SQL d'origine
   */
  public AttachmentWriteDeniedException(Throwable cause) {
    super("droit INSERT sur attachment absent (BOARD_GRANT_COMMENT_FILES)", cause);
  }
}
