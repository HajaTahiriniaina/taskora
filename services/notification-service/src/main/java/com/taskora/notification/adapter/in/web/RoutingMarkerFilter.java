package com.taskora.notification.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Marqueur {@code X-Taskora-Backend: notification} sur toute réponse du port 8080, seulement si
 * {@code NOTIFICATION_ROUTING_MARKER=on} (SC-NOTIF-008).
 */
public final class RoutingMarkerFilter extends OncePerRequestFilter {
  private final boolean enabled;

  /**
   * Crée le filtre.
   *
   * @param enabled vrai si le marqueur est activé
   */
  public RoutingMarkerFilter(boolean enabled) {
    this.enabled = enabled;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (enabled) {
      response.setHeader("X-Taskora-Backend", "notification");
    }
    chain.doFilter(request, response);
  }
}
