package com.taskora.imports.domain.file;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Ligne de la file, relue après la prise. Ni l'URL ni le nom ne sont journalisés.
 *
 * @param id identifiant dans la file
 * @param boardId tableau
 * @param cardId carte
 * @param trelloId identifiant Trello de la pièce jointe
 * @param url adresse du fichier chez Trello
 * @param name nom brut
 * @param bytes taille annoncée
 * @param date date Trello, {@code yyyy-MM-dd HH:mm:ss} telle qu'enregistrée
 * @param cover couverture de la carte chez Trello
 * @param uploaderId auteur, ou nul
 * @param error compteur de délai d'une ligne en attente
 */
public record QueuedFile(
    long id,
    long boardId,
    long cardId,
    String trelloId,
    String url,
    String name,
    long bytes,
    String date,
    boolean cover,
    @Nullable Long uploaderId,
    @Nullable String error) {

  @Override
  public String toString() {
    return "QueuedFile[id=" + id + "]";
  }
}
