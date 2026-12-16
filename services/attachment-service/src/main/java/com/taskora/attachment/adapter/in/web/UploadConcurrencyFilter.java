package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.http.server.PathContainer;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Limiteur de téléversements simultanés (A-ATT-20 point 4, DV-17) : une place est prise avant toute
 * lecture du corps, sur les deux {@code POST}, et rendue en {@code finally}. Enregistré après la
 * sécurité : une requête sans jeton valide n'occupe aucune place.
 */
public final class UploadConcurrencyFilter extends OncePerRequestFilter {
  private static final PathPattern CARD =
      PathPatternParser.defaultInstance.parse("/api/cards/{id}/attachments");
  private static final PathPattern RICH_TEXT =
      PathPatternParser.defaultInstance.parse("/api/uploads");

  private final Semaphore slots;
  private final Duration maxWait;

  /**
   * Crée le limiteur.
   *
   * @param slots nombre de places
   * @param maxWait attente maximale d'une place
   */
  public UploadConcurrencyFilter(int slots, Duration maxWait) {
    this.slots = new Semaphore(slots, true);
    this.maxWait = maxWait;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    if (!"POST".equals(request.getMethod())) {
      return true;
    }
    PathContainer path = PathContainer.parsePath(request.getRequestURI());
    return !CARD.matches(path) && !RICH_TEXT.matches(path);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    boolean acquired;
    try {
      acquired = slots.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      acquired = false;
    }
    if (!acquired) {
      WebErrors.json(response, 503, WebErrors.INTERNAL);
      return;
    }
    try {
      chain.doFilter(request, response);
    } finally {
      slots.release();
    }
  }
}
