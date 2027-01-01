package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import java.util.function.Consumer;

/** Copie complète d'un tableau pour l'application mobile (SC-MOB-030 à 034, B-ADR-19). */
public interface CopyBoardQuery {

  /**
   * Lit la copie et la livre. Le nombre de copies en mémoire est borné : la copie ne doit pas être
   * gardée après {@code delivery}, qui s'exécute hors transaction et comprend l'envoi.
   *
   * @param caller appelant, membre du tableau
   * @param board tableau
   * @param delivery rendu et envoi de la copie ; jamais appelé en cas de refus
   * @throws com.taskora.board.domain.exception.BoardCopyBusyException trop de copies à la fois
   * @throws com.taskora.board.domain.exception.BoardTooLargeToCopyException tableau trop volumineux
   */
  void copy(UserId caller, BoardId board, Consumer<BoardCopyView> delivery);
}
