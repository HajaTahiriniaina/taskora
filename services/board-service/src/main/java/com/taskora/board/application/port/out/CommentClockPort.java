package com.taskora.board.application.port.out;

import java.time.LocalDateTime;

/**
 * Heure murale de Paris ({@code LegacyClock}, B-ADR-11) commune aux lignes d'un commentaire (R4).
 */
public interface CommentClockPort {

  /**
   * Heure murale courante, à la seconde.
   *
   * @return date
   */
  LocalDateTime now();
}
