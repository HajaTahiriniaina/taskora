package com.taskora.identity.domain.exception;

import java.io.Serial;

/** Lien de mot de passe refusé, quelle qu'en soit la cause (400). */
public class LinkRejectedException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
}
