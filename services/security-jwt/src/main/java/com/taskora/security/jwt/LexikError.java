package com.taskora.security.jwt;

/** Motifs de refus au format Lexik, avec le message exact du corps JSON. */
public enum LexikError {
  NOT_FOUND("JWT Token not found"),
  INVALID("Invalid JWT Token"),
  EXPIRED("Expired JWT Token");

  private final String message;

  LexikError(String message) {
    this.message = message;
  }

  /**
   * Message du corps de la réponse 401.
   *
   * @return le message Lexik
   */
  public String message() {
    return message;
  }
}
