package com.taskora.attachment.adapter.in.web.security;

import com.taskora.attachment.adapter.in.web.WebErrors;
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
 * Secret d'un service appelant : board sur {@code /internal/**} (A-ATT-26), import-service sur
 * {@code /internal/imports/**} (I-ADR-15). Contrôlé en temps constant, avant toute lecture du
 * corps. Avec le bon secret, toute autre méthode que {@code POST} répond 404.
 */
public final class InternalSecretFilter extends OncePerRequestFilter {
  /** Rôle de l'appelant authentifié. */
  public static final String ROLE = "INTERNAL_BOARD";

  private static final String HEADER = "X-Internal-Secret";
  private static final String DENIED = "Accès interne refusé.";

  private final byte[] expected;

  /**
   * Crée le filtre.
   *
   * @param secret secret attendu ; vide, tout est refusé
   */
  public InternalSecretFilter(String secret) {
    this.expected = secret.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String given = request.getHeader(HEADER);
    if (given == null
        || expected.length == 0
        || !MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8))) {
      SecurityContextHolder.clearContext();
      writeDenied(response);
      return;
    }
    if (!"POST".equals(request.getMethod())) {
      WebErrors.json(response, HttpServletResponse.SC_NOT_FOUND, WebErrors.NOT_FOUND);
      return;
    }
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        new PreAuthenticatedAuthenticationToken(
            "board", null, List.of(new SimpleGrantedAuthority("ROLE_" + ROLE))));
    SecurityContextHolder.setContext(context);
    chain.doFilter(request, response);
  }

  /**
   * Refus.
   *
   * @param response réponse
   * @throws IOException écriture impossible
   */
  public void writeDenied(HttpServletResponse response) throws IOException {
    WebErrors.json(response, HttpServletResponse.SC_UNAUTHORIZED, DENIED);
  }
}
