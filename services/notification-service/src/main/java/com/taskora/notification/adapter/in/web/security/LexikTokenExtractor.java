package com.taskora.notification.adapter.in.web.security;

import jakarta.servlet.http.HttpServletRequest;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.http.HttpHeaders;

/*
 * Copie de LexikTokenExtractor de board-service
 * (services/board-service/src/main/java/com/taskora/board/adapter/in/web/security/, commit 874f935,
 * état TK-1), N-ADR-11 point 1 : copie plutôt que module partagé. Différence : ligne package.
 */

/**
 * AuthorizationHeaderTokenExtractor de Lexik (copie d'identity, B-ADR-2 point 2) : l'en-tête doit
 * se découper en exactement deux morceaux sur l'espace, le premier valant « Bearer » (casse
 * ignorée, {@code strcasecmp}). Sinon : aucun jeton.
 */
public final class LexikTokenExtractor {
  private static final String PREFIX = "Bearer";

  /**
   * Le jeton, ou null s'il est absent (→ « JWT Token not found »).
   *
   * @param request requête
   * @return jeton
   */
  public @Nullable String extract(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || header.isEmpty()) {
      return null;
    }
    String[] parts = header.split(" ", -1);
    if (parts.length != 2 || !PREFIX.equalsIgnoreCase(parts[0]) || parts[1].isEmpty()) {
      return null;
    }
    return parts[1];
  }
}
