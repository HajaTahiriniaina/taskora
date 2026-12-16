package com.taskora.attachment.domain.exception;

import java.io.Serial;

/** Garde E3 : l'appelant n'est ni l'auteur ni un gestionnaire (403, DV-16). */
public final class ForbiddenOperationException extends AttachmentDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Message du contrat. */
  public static final String NOT_AUTHOR_OR_MANAGER =
      "Seul l\u2019auteur de la pièce jointe ou un administrateur du tableau peut la modifier.";

  /** Crée le refus. */
  public ForbiddenOperationException() {
    super(NOT_AUTHOR_OR_MANAGER);
  }
}
