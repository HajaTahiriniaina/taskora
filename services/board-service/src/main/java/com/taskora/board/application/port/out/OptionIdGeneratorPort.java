package com.taskora.board.application.port.out;

/** Identifiant d'une option de champ sans {@code id} ({@code bin2hex(random_bytes(4))}). */
public interface OptionIdGeneratorPort {

  /**
   * Nouvel identifiant.
   *
   * @return 8 hexadécimaux minuscules
   */
  String next();
}
