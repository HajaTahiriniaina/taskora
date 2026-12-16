package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Méthodes des trois chemins de T2 : toute méthode non servie répond 405 avant l'authentification,
 * avec le corps de Symfony, sans en-tête {@code Allow} (A-ATT-20 point 2).
 */
public final class T2MethodGateFilter extends OncePerRequestFilter {
  private record Gate(Pattern path, Set<String> served, String allow) {}

  private static final List<Gate> GATES =
      List.of(
          new Gate(
              Pattern.compile("^/api/cards/[^/]+/attachments$"),
              Set.of("GET", "HEAD", "POST"),
              "GET, POST"),
          new Gate(
              Pattern.compile("^/api/attachments/[^/]+$"),
              Set.of("PATCH", "DELETE"),
              "PATCH, DELETE"),
          new Gate(Pattern.compile("^/api/uploads$"), Set.of("POST"), "POST"));

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    String method = request.getMethod();
    for (Gate gate : GATES) {
      if (gate.path().matcher(path).matches() && !gate.served().contains(method)) {
        refuse(request, response, gate.allow());
        return;
      }
    }
    chain.doFilter(request, response);
  }

  private static void refuse(HttpServletRequest request, HttpServletResponse response, String allow)
      throws IOException {
    String header = request.getHeader("Host");
    String host =
        header == null || header.isEmpty()
            ? request.getServerName() + ":" + request.getServerPort()
            : header;
    if (host.endsWith(":80")) {
      host = host.substring(0, host.length() - 3);
    }
    WebErrors.json(
        response,
        405,
        "No route found for \""
            + request.getMethod()
            + " http://"
            + host
            + request.getRequestURI()
            + "\": Method Not Allowed (Allow: "
            + allow
            + ")");
  }
}
