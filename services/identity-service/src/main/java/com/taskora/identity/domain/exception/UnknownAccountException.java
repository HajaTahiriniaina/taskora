package com.taskora.identity.domain.exception;

import java.io.Serial;

/** Aucun compte pour l'adresse demandée (commande serveur seulement). */
public class UnknownAccountException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
}
