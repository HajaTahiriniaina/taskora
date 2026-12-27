package com.taskora.board.domain.model;

/**
 * Fichier d'un export Trello laissé sur Trello (IF20).
 *
 * @param cardId carte qui reçoit le lien
 * @param name nom du fichier, écrit tel quel
 * @param url adresse Trello, écrite telle quelle
 */
public record TrelloLink(int cardId, String name, String url) {

  /** Sans le nom ni l'adresse : données des utilisateurs. */
  @Override
  public String toString() {
    return "TrelloLink[cardId=" + cardId + "]";
  }
}
