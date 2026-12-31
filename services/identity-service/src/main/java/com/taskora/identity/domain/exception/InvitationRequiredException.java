package com.taskora.identity.domain.exception;

import java.io.Serial;

/** Inscription sans jeton valable en mode invitation (403). */
public class InvitationRequiredException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
}
