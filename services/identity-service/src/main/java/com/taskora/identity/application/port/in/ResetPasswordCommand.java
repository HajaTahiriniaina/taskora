package com.taskora.identity.application.port.in;

/** Nouveau mot de passe par lien ; null = absent. */
public record ResetPasswordCommand(String token, String password) {
  @Override
  public String toString() {
    return "ResetPasswordCommand[***]";
  }
}
