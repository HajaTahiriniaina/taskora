package com.taskora.identity.adapter.in.web;

import com.taskora.identity.application.port.in.SessionResult;

/** {"token","refreshToken","refreshExpiresAt","user"}, échéance en ISO 8601 UTC à la seconde. */
public record SessionResponse(
    String token, String refreshToken, String refreshExpiresAt, UserResponse user)
    implements LoginResponse {
  public static SessionResponse of(SessionResult result) {
    return new SessionResponse(
        result.token(),
        result.refreshToken(),
        result.refreshExpiresAt().toString(),
        UserResponse.of(result.user()));
  }

  /** Spring journalise le corps des réponses en DEBUG : jamais les jetons. */
  @Override
  public String toString() {
    return "SessionResponse[refreshExpiresAt=" + refreshExpiresAt + "]";
  }
}
