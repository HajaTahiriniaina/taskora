package com.taskora.imports.domain.file;

import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Ce qu'une passe a fait.
 *
 * @param transferred fichiers copiés
 * @param errors fichiers mis en échec
 * @param retryAfter secondes avant la passe suivante, ou nul
 */
public record PassResult(
    List<Transferred> transferred, List<Failed> errors, @Nullable Integer retryAfter) {

  /**
   * Fichier copié.
   *
   * @param name nom
   * @param cardId carte
   */
  public record Transferred(String name, long cardId) {}

  /**
   * Fichier mis en échec.
   *
   * @param name nom
   * @param error motif
   */
  public record Failed(String name, String error) {}
}
