package com.taskora.notification.adapter.in.web.security;

import com.taskora.notification.application.port.in.ResolveAuthenticatedUserUseCase;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

/** Squelette de T1 (BackTesteur) : filtre JWT copié de board-service (B-ADR-2, état TK-1). */
public final class LexikCompatibleJwtFilter extends OncePerRequestFilter {

  /**
   * Crée le filtre.
   *
   * @param resolver résolution de l'appelant
   * @param extractor extraction du jeton
   * @param entryPoint écriture du 401
   */
  public LexikCompatibleJwtFilter(
      ResolveAuthenticatedUserUseCase resolver,
      LexikTokenExtractor extractor,
      LexikAuthenticationEntryPoint entryPoint) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
