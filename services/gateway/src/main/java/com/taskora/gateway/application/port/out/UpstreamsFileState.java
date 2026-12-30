package com.taskora.gateway.application.port.out;

/** État du fichier d'amonts, relu à chaud par son adapter. */
public interface UpstreamsFileState {

  /**
   * Indique si le fichier a été lu au moins une fois (G-ADR-12).
   *
   * @return faux tant qu'aucun fichier reconnu n'a été vu
   */
  boolean loaded();
}
