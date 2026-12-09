package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Dernier rempart : toute exception qui traverse la chaîne avant validation de la réponse devient
 * le 500 de la zone (page HTML pour {@code /uploads}, JSON ailleurs). Après validation, il n'y a
 * plus rien à corriger : la réponse s'achève sans trace. Le journal ne porte que le nom de classe.
 */
public final class ErrorBoundaryFilter extends OncePerRequestFilter {
  private static final Logger LOG = LoggerFactory.getLogger(ErrorBoundaryFilter.class);

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    try {
      chain.doFilter(request, response);
    } catch (IOException | ServletException | RuntimeException e) {
      LOG.error("unhandled error class={}", e.getClass().getName());
      if (!response.isCommitted()) {
        WebErrors.forZone(request, response, 500);
      }
    }
  }
}
