package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.domain.model.PhpJsonEncoder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code /api/attachments/{id}/content} : seules {@code GET} et {@code HEAD} sont servies ; toute
 * autre méthode (y compris {@code OPTIONS}) répond 405 avant l'authentification, avec le corps de
 * Symfony ({@code No route found for "<M> <URL>": Method Not Allowed (Allow: GET)}), sans en-tête
 * {@code Allow} (A-ATT-14 point 1).
 */
public final class ContentMethodGateFilter extends OncePerRequestFilter {
  private static final Pattern CONTENT = Pattern.compile("^/api/attachments/[^/]+/content$");

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String method = request.getMethod();
    boolean read = "GET".equals(method) || "HEAD".equals(method);
    String path = request.getRequestURI();
    if (read || !CONTENT.matcher(path).matches()) {
      chain.doFilter(request, response);
      return;
    }
    String message =
        "No route found for \""
            + method
            + " http://"
            + host(request)
            + path
            + query(request.getQueryString())
            + "\": Method Not Allowed (Allow: GET)";
    byte[] body = PhpJsonEncoder.encode(Map.of("error", message)).getBytes(StandardCharsets.UTF_8);
    response.setStatus(405);
    response.setHeader("Cache-Control", "no-cache, private");
    response.setContentType("application/json");
    response.setContentLength(body.length);
    response.getOutputStream().write(body);
    response.flushBuffer();
  }

  /** Hôte de la requête ; le port n'apparaît que s'il n'est pas 80. */
  private static String host(HttpServletRequest request) {
    String header = request.getHeader("Host");
    String host =
        header == null || header.isEmpty()
            ? request.getServerName() + ":" + request.getServerPort()
            : header;
    return host.endsWith(":80") ? host.substring(0, host.length() - 3) : host;
  }

  private static String query(@Nullable String query) {
    return query == null || query.isEmpty() ? "" : "?" + query;
  }
}
