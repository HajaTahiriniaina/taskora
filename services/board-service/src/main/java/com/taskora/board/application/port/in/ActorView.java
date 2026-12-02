package com.taskora.board.application.port.in;

/**
 * Auteur d'un commentaire ou d'une entrée d'historique : un utilisateur, un auteur externe (import
 * Trello : {@code id} 0, {@code external} vrai, nom importé) ou, pour l'historique, un compte
 * supprimé ({@code id} 0, nom {@code Utilisateur supprimé}, {@code external} faux).
 *
 * @param id compte, ou 0 (externe ou supprimé)
 * @param name nom
 * @param email e-mail, vide pour un auteur externe ou supprimé
 * @param avatarColor couleur d'avatar ({@code #94a3b8} pour un auteur externe ou supprimé)
 * @param external vrai pour un auteur externe : la clé {@code external} n'est écrite que dans ce
 *     cas
 */
public record ActorView(int id, String name, String email, String avatarColor, boolean external) {

  /** Couleur d'avatar d'un auteur externe ou d'un compte supprimé. */
  public static final String NEUTRAL_COLOR = "#94a3b8";

  /**
   * Utilisateur existant.
   *
   * @param user utilisateur
   * @return auteur
   */
  public static ActorView of(UserView user) {
    return new ActorView(user.id(), user.name(), user.email(), user.avatarColor(), false);
  }

  /**
   * Auteur externe (import Trello).
   *
   * @param name nom importé
   * @return auteur externe
   */
  public static ActorView external(String name) {
    return new ActorView(0, name, "", NEUTRAL_COLOR, true);
  }

  /**
   * Compte supprimé (acteur d'historique dont le compte n'existe plus).
   *
   * @return acteur supprimé
   */
  public static ActorView deleted() {
    return new ActorView(0, "Utilisateur supprimé", "", NEUTRAL_COLOR, false);
  }
}
