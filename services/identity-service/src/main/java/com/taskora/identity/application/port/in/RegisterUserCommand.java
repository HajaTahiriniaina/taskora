package com.taskora.identity.application.port.in;

/**
 * Champs de l'inscription, déjà contrôlés comme chaînes JSON par l'adapter web (E17) ; null =
 * absent.
 *
 * @param inviteToken jeton d'inscription, ignoré en mode public
 */
public record RegisterUserCommand(String name, String email, String password, String inviteToken) {

  /** Inscription sans jeton. */
  // Seul null admis, sans annotation : application ne dépend que du JDK (ArchUnit).
  @SuppressWarnings("nullness")
  public RegisterUserCommand(String name, String email, String password) {
    this(name, email, password, null);
  }

  /** Masqué : mot de passe, jeton et données personnelles ne sont jamais cités. */
  @Override
  public String toString() {
    return "RegisterUserCommand[***]";
  }
}
