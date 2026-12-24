package com.taskora.imports.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Un import à la fois (I-ADR-11 point 4) : la place est prise après l'authentification et avant la
 * lecture du multipart, donc un seul fichier est reçu et analysé ; au-delà de 20 s d'attente, 503.
 */
public final class ImportSlotFilter extends OncePerRequestFilter {
  private static final Duration WAIT = Duration.ofSeconds(20);
  private static final byte[] BUSY =
      "{\"error\":\"Un autre import est en cours. Réessayez dans une minute.\"}"
          .getBytes(StandardCharsets.UTF_8);

  /** Seul envoi multipart admis : aussi la règle de {@link ImportMultipartResolver}. */
  static final RequestMatcher UPLOAD =
      PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/import/trello");

  private final Semaphore slot = new Semaphore(1, true);

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !UPLOAD.matches(request);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (!acquire()) {
      response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
      response.setContentType("application/json");
      response.setContentLength(BUSY.length);
      response.getOutputStream().write(BUSY);
      response.flushBuffer();
      return;
    }
    try {
      chain.doFilter(request, response);
    } finally {
      slot.release();
    }
  }

  private boolean acquire() {
    try {
      return slot.tryAcquire(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }
}
