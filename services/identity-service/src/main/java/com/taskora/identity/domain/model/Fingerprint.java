package com.taskora.identity.domain.model;

/**
 * Empreinte SHA-256 d'un secret, en hexadécimal ; jamais affichée.
 *
 * @param hex 64 caractères hexadécimaux
 */
public record Fingerprint(String hex) {
  @Override
  public String toString() {
    return "Fingerprint[***]";
  }
}
