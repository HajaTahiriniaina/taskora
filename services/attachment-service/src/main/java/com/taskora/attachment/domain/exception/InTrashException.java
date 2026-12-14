package com.taskora.attachment.domain.exception;

import java.io.Serial;

/** Carte, liste ou tableau dans la corbeille, pour un membre du tableau (404, A-ATT-6). */
public final class InTrashException extends AttachmentDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Carte, liste ou tableau de la liste dans la corbeille. */
  public static final String ITEM = "Cet élément est dans la corbeille.";

  /** Tableau de la carte dans la corbeille. */
  public static final String BOARD = "Ce tableau est dans la corbeille.";

  /**
   * Crée l'exception.
   *
   * @param message {@link #ITEM} ou {@link #BOARD}
   */
  public InTrashException(String message) {
    super(message);
  }
}
