package com.taskora.imports.application.port.in;

import com.taskora.imports.domain.file.QueueState;

/** État de la file d'un tableau. */
public interface FileStatusQuery {
  /**
   * Compteurs et premiers échecs.
   *
   * @param boardId tableau
   * @return état
   */
  QueueState state(long boardId);
}
