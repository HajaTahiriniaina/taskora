package com.taskora.notification.adapter.in.web.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * Squelette de T1 (BackTesteur) : 401 Lexik {@code {"code":401,"message":…}} avec {@code
 * WWW-Authenticate: Bearer}, copie de board-service.
 */
public final class LexikAuthenticationEntryPoint implements AuthenticationEntryPoint {

  @Override
  public void commence(
      HttpServletRequest request,
      HttpServletResponse response,
      AuthenticationException authException) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Écrit le 401.
   *
   * @param response réponse
   * @param message message Lexik
   */
  public void write(HttpServletResponse response, String message) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
