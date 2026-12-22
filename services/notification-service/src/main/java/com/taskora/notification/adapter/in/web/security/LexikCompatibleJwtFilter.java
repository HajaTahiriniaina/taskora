package com.taskora.notification.adapter.in.web.security;

import com.taskora.notification.application.port.in.AuthenticatedUser;
import com.taskora.notification.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.notification.domain.exception.TokenRejectedException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/*
 * Copie de LexikCompatibleJwtFilter de board-service
 * (services/board-service/src/main/java/com/taskora/board/adapter/in/web/security/, commit 874f935,
 * état TK-1), N-ADR-11 point 1. Différences : ligne package, imports, et filtre limité aux
 * zones authentifiées : /api/notifications (T1) et /api/push (T2).
 */

/**
 * Filtre JWT compatible Lexik (repris d'identity, B-ADR-2) : extraction « Bearer », validation
 * RS256 avec la clé publique seule et précédence des messages de §8.1, puis résolution de
 * l'appelant ({@code uid} ou {@code username}) par une seule lecture de {@code taskora.user}.
 */
public final class LexikCompatibleJwtFilter extends OncePerRequestFilter {
  private static final List<SimpleGrantedAuthority> AUTHORITIES =
      List.of(new SimpleGrantedAuthority("ROLE_USER"));

  /** Chemin routé (décodé, normalisé), jamais l'URI brute (§12.4 B1). */
  private static final RequestMatcher NOTIFICATIONS =
      new OrRequestMatcher(
          PathPatternRequestMatcher.withDefaults().matcher("/api/notifications/**"),
          PathPatternRequestMatcher.withDefaults().matcher("/api/push/**"));

  private final ResolveAuthenticatedUserUseCase resolver;
  private final LexikTokenExtractor extractor;
  private final LexikAuthenticationEntryPoint entryPoint;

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
    this.resolver = resolver;
    this.extractor = extractor;
    this.entryPoint = entryPoint;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !NOTIFICATIONS.matches(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String token = extractor.extract(request);
    if (token == null) {
      // Pas de jeton : la règle d'autorisation déclenche le point d'entrée (« JWT Token not found
      // »).
      chain.doFilter(request, response);
      return;
    }
    AuthenticatedUser user;
    try {
      user = resolver.resolve(token);
    } catch (TokenRejectedException e) {
      SecurityContextHolder.clearContext();
      entryPoint.write(response, e.rejection().message());
      return;
    }
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(user, null, AUTHORITIES));
    SecurityContextHolder.setContext(context);
    chain.doFilter(request, response);
  }
}
