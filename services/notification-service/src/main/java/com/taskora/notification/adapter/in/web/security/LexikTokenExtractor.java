package com.taskora.notification.adapter.in.web.security;

import jakarta.servlet.http.HttpServletRequest;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Squelette de T1 (BackTesteur) : copie de {@code LexikTokenExtractor} de board-service (état TK-1,
 * B-ADR-2 point 2).
 */
public final class LexikTokenExtractor {

  /**
   * Le jeton, ou null s'il est absent (→ « JWT Token not found »).
   *
   * @param request requête
   * @return jeton
   */
  public @Nullable String extract(HttpServletRequest request) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
