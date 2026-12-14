package com.taskora.attachment.adapter.in.web.security;

import com.taskora.attachment.adapter.in.web.WebErrors;
import com.taskora.attachment.domain.exception.TokenRejection;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * 401 au format Lexik : {"code":401,"message":…}, {@code Cache-Control: no-cache, private}, {@code
 * Content-Type: application/json} sans charset et {@code WWW-Authenticate: Bearer} (A4).
 */
public final class LexikAuthenticationEntryPoint implements AuthenticationEntryPoint {
  /** Aucun jeton dans la requête d'une route protégée. */
  @Override
  public void commence(
      HttpServletRequest request,
      HttpServletResponse response,
      AuthenticationException authException)
      throws IOException {
    write(response, TokenRejection.NOT_FOUND.message());
  }

  /**
   * Écrit le 401.
   *
   * @param response réponse
   * @param message message Lexik
   * @throws IOException erreur d'écriture
   */
  public void write(HttpServletResponse response, String message) throws IOException {
    WebErrors.unauthorized(response, message);
  }
}
