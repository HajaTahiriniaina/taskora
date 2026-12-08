package com.taskora.attachment.domain.model;

/** Résultat de {@link RenameRule#apply}. */
public sealed interface RenameResult {
  /**
   * Nouveau nom.
   *
   * @param name nom final
   */
  record Renamed(String name) implements RenameResult {}

  /**
   * Refus (400 de Symfony).
   *
   * @param message message exact
   */
  record Rejected(String message) implements RenameResult {}
}
