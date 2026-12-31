package com.taskora.board.application.port.in;

import java.util.Optional;

/** Jeton d'inscription rendu à qui a le droit d'en distribuer (SC-PROD-106). */
public interface IssueSignupLinkUseCase {
  /**
   * À appeler après une invitation enregistrée.
   *
   * @param callerEmail e-mail stocké de l'appelant
   * @param invitedEmail e-mail normalisé de la personne invitée
   * @return le jeton, ou vide
   */
  Optional<String> issue(String callerEmail, String invitedEmail);
}
