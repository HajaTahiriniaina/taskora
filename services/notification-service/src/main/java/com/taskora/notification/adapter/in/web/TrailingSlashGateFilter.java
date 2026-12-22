package com.taskora.notification.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Arrêt des {@code GET}/{@code HEAD} avec barre finale, placé après la règle d'autorisation : une
 * requête n'arrive ici qu'avec un jeton valide. Il n'écrit rien et ne sert aucun contrôleur ; il
 * signale à {@link NotificationRouteFilter} que le 301 peut partir.
 */
public final class TrailingSlashGateFilter extends OncePerRequestFilter {
  private static final String STATE = TrailingSlashGateFilter.class.getName() + ".state";

  private enum State {
    PENDING,
    AUTHORIZED
  }

  /**
   * Marque la requête comme redirection en attente et la présente à la chaîne sur le chemin sans
   * barre (le pare-feu de Spring Security refuse « // »).
   */
  static HttpServletRequest pending(HttpServletRequest request, String path) {
    request.setAttribute(STATE, State.PENDING);
    return new HttpServletRequestWrapper(request) {
      @Override
      public String getRequestURI() {
        return path;
      }

      @Override
      public StringBuffer getRequestURL() {
        return new StringBuffer(request.getScheme())
            .append("://")
            .append(request.getServerName())
            .append(':')
            .append(request.getServerPort())
            .append(path);
      }

      @Override
      public String getServletPath() {
        return path;
      }
    };
  }

  /** Vrai si la requête en attente a franchi la règle d'autorisation. */
  static boolean authorized(HttpServletRequest request) {
    return request.getAttribute(STATE) == State.AUTHORIZED;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (request.getAttribute(STATE) == State.PENDING) {
      request.setAttribute(STATE, State.AUTHORIZED);
      return;
    }
    chain.doFilter(request, response);
  }
}
