package com.taskora.identity.domain.model;

/** Mode d'inscription (TASKORA_REGISTRATION). */
public enum RegistrationMode {
  /** Il faut un jeton d'inscription valable pour l'e-mail. */
  INVITATION,
  /** Ouverte à tous. */
  PUBLIC
}
