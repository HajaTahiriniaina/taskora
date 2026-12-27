package com.taskora.imports.domain.file;

/**
 * Fichier à laisser sur Trello, relu après la prise. Ni le nom ni l'URL ne sont journalisés.
 *
 * @param id identifiant dans la file
 * @param cardId carte
 * @param name nom brut
 * @param url adresse du fichier chez Trello
 */
public record LeftFile(long id, long cardId, String name, String url) {

  @Override
  public String toString() {
    return "LeftFile[id=" + id + "]";
  }
}
