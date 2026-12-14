package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code /uploads/**} : toute méthode autre que {@code GET} et {@code HEAD} répond la page 404 de
 * Symfony (jamais 405, {@code TRACE} compris), avant la sécurité et le routage (A-ATT-13 point 1).
 */
public final class UploadMethodGateFilter extends OncePerRequestFilter {

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String method = request.getMethod();
    boolean read = "GET".equals(method) || "HEAD".equals(method);
    if (!read && WebErrors.zoneOf(request.getRequestURI()) == WebErrors.Zone.UPLOADS) {
      WebErrors.html(response, 404, false);
      return;
    }
    chain.doFilter(request, response);
  }
}
