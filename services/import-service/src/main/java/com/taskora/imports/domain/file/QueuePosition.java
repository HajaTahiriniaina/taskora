package com.taskora.imports.domain.file;

/**
 * Place d'un fichier dans le parcours par carte puis identifiant.
 *
 * @param cardId carte
 * @param fileId fichier
 */
public record QueuePosition(long cardId, long fileId) {
  /** Avant le premier fichier. */
  public static final QueuePosition START = new QueuePosition(0, 0);
}
