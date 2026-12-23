package com.taskora.imports.adapter.in.web.security;

/*
 * Copie de LexikCompatibleJwtFilter de notification-service (N-ADR-11 point 1), I-ADR-9 point 1.
 * Différences : ligne package, imports, routes d'import, et le principal est AuthenticatedUser(id).
 */

import com.taskora.imports.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.imports.domain.exception.TokenRejectedException;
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
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Filtre JWT compatible Lexik (B-ADR-2) : extraction « Bearer », validation RS256 avec la clé
 * publique seule, puis résolution de l'appelant par une lecture de {@code taskora.user}.
 */
public final class LexikCompatibleJwtFilter extends OncePerRequestFilter {
  private static final List<SimpleGrantedAuthority> AUTHORITIES =
      List.of(new SimpleGrantedAuthority("ROLE_USER"));

  private final RequestMatcher authenticated;
  private final ResolveAuthenticatedUserUseCase resolver;
  private final LexikTokenExtractor extractor;
  private final LexikAuthenticationEntryPoint entryPoint;

  /**
   * Crée le filtre.
   *
   * @param authenticated routes authentifiées (chemin routé, jamais l'URI brute)
   * @param resolver résolution de l'appelant
   * @param extractor extraction du jeton
   * @param entryPoint écriture du 401
   */
  public LexikCompatibleJwtFilter(
      RequestMatcher authenticated,
      ResolveAuthenticatedUserUseCase resolver,
      LexikTokenExtractor extractor,
      LexikAuthenticationEntryPoint entryPoint) {
    this.authenticated = authenticated;
    this.resolver = resolver;
    this.extractor = extractor;
    this.entryPoint = entryPoint;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !authenticated.matches(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String token = extractor.extract(request);
    if (token == null) {
      // La règle d'autorisation déclenche le point d'entrée (« JWT Token not found »).
      chain.doFilter(request, response);
      return;
    }
    long userId;
    try {
      userId = resolver.resolve(token);
    } catch (TokenRejectedException e) {
      SecurityContextHolder.clearContext();
      entryPoint.write(response, e.rejection().message());
      return;
    }
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(
            new AuthenticatedUser(userId), null, AUTHORITIES));
    SecurityContextHolder.setContext(context);
    chain.doFilter(request, response);
  }
}
