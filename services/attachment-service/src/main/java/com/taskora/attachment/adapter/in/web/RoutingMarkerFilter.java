package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Marqueur {@code X-Taskora-Backend: attachment} sur toute réponse du port 8080, seulement si
 * {@code ATTACHMENT_ROUTING_MARKER=on} (SC-ATTACH-018, recette et CI).
 */
public final class RoutingMarkerFilter extends OncePerRequestFilter {
  /** Nom de l'en-tête. */
  public static final String HEADER = "X-Taskora-Backend";

  /** Valeur de l'en-tête. */
  public static final String VALUE = "attachment";

  private final boolean enabled;

  /**
   * Crée le filtre.
   *
   * @param enabled vrai si {@code ATTACHMENT_ROUTING_MARKER=on}
   */
  public RoutingMarkerFilter(boolean enabled) {
    this.enabled = enabled;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (enabled) {
      // Posé avant la chaîne : présent même si la réponse est validée par une erreur.
      response.setHeader(HEADER, VALUE);
    }
    chain.doFilter(request, response);
  }
}
