package com.taskora.board.adapter.in.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code /internal/imports/**} (I-ADR-10 point 1) : seul le secret d'import-service est accepté,
 * comparé en temps constant, avant toute lecture du corps. Secret attendu vide : tout est refusé.
 */
public final class ImportSecretFilter extends OncePerRequestFilter {
  /** Autorité propre à import-service. */
  public static final String ROLE = "INTERNAL_IMPORT";

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final byte[] expected;
  private final String deniedMessage;

  /**
   * Crée le filtre.
   *
   * @param importToBoardSecret secret attendu, vide pour fermer l'endpoint
   * @param deniedMessage corps du 401
   */
  public ImportSecretFilter(String importToBoardSecret, String deniedMessage) {
    this.expected = importToBoardSecret.getBytes(StandardCharsets.UTF_8);
    this.deniedMessage = deniedMessage;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String given = request.getHeader(InternalSecretFilter.HEADER);
    if (expected.length == 0
        || given == null
        || !MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8))) {
      SecurityContextHolder.clearContext();
      writeDenied(response);
      return;
    }
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        new PreAuthenticatedAuthenticationToken(
            "import", null, List.of(new SimpleGrantedAuthority("ROLE_" + ROLE))));
    SecurityContextHolder.setContext(context);
    chain.doFilter(request, response);
  }

  /** Écrit le 401 {@code {"error":"Accès interne refusé."}}. */
  public void writeDenied(HttpServletResponse response) throws IOException {
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getOutputStream().write(JSON.writeValueAsBytes(Map.of("error", deniedMessage)));
  }
}
