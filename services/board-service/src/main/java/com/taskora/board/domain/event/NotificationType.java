package com.taskora.board.domain.event;

import java.util.Locale;

/** Types de notification ({@code NotificationType} de board-service.internal.yaml). */
public enum NotificationType {
  /** Ajout à un tableau (direct ou consommation d'invitation). */
  BOARD_INVITE,
  /** Arrivée d'un membre, pour les autres membres. */
  MEMBER_JOINED,
  /** Retrait par un gestionnaire (sans tableau associé). */
  MEMBER_REMOVED,
  /** Assignation d'une carte (T2), à l'assigné. */
  CARD_ASSIGNED,
  /** Déplacement d'une carte vers une autre liste (T2), aux assignés. */
  CARD_MOVED,
  /** Échéance fixée ou modifiée (T2), aux assignés. */
  CARD_DUE,
  /** Commentaire (T4), aux assignés, au créateur et aux membres mentionnés. */
  CARD_COMMENT;

  /**
   * Valeur du contrat ({@code board_invite}…).
   *
   * @return valeur en minuscules
   */
  public String value() {
    return name().toLowerCase(Locale.ROOT);
  }
}
