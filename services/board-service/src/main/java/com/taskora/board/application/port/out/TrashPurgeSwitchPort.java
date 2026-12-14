package com.taskora.board.application.port.out;

/** Lecture de l'interrupteur persistant de la purge, à chaque tic et à chaque passe. */
public interface TrashPurgeSwitchPort {

  /**
   * Relit l'état (jamais mis en cache).
   *
   * @return état courant
   */
  PurgeSwitchState read();
}
