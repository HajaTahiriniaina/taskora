package com.taskora.notification.adapter.in.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code /internal/**} (N-ADR-13 point 1, U12) : appliqué à toute requête de la chaîne interne,
 * choisie sur le chemin routé. Seul {@code INTERNAL_SECRET_BOARD_TO_NOTIFICATION} est accepté,
 * comparé en temps constant ; son absence, un autre secret ou un JWT → 401 {@code Accès interne
 * refusé.} avant toute lecture du corps et toute requête SQL.
 */
public final class InternalSecretFilter extends OncePerRequestFilter {
  /** Autorité posée sur une requête acceptée, exigée par la chaîne {@code /internal/**}. */
  public static final String ROLE = "INTERNAL_BOARD";

  private static final String HEADER = "X-Internal-Secret";
  private static final String CALLER = "board";
  private static final List<SimpleGrantedAuthority> AUTHORITIES =
      List.of(new SimpleGrantedAuthority("ROLE_" + ROLE));
  private static final byte[] DENIED =
      "{\"error\":\"Accès interne refusé.\"}".getBytes(StandardCharsets.UTF_8);

  private final byte[] expected;

  /**
   * Crée le filtre.
   *
   * @param boardToNotificationSecret secret attendu, validé au démarrage
   */
  public InternalSecretFilter(String boardToNotificationSecret) {
    this.expected = boardToNotificationSecret.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String given = request.getHeader(HEADER);
    boolean accepted =
        given != null
            && expected.length > 0
            && MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8));
    if (!accepted) {
      SecurityContextHolder.clearContext();
      writeDenied(response);
      return;
    }
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(new PreAuthenticatedAuthenticationToken(CALLER, null, AUTHORITIES));
    SecurityContextHolder.setContext(context);
    chain.doFilter(request, response);
  }

  /**
   * Écrit le 401, avec les en-têtes de {@code JsonResponse} de Symfony.
   *
   * @param response réponse
   * @throws IOException écriture impossible
   */
  public void writeDenied(HttpServletResponse response) throws IOException {
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    response.setHeader("Cache-Control", "no-cache, private");
    response.setContentType("application/json");
    response.setContentLength(DENIED.length);
    response.getOutputStream().write(DENIED);
    response.flushBuffer();
  }
}
