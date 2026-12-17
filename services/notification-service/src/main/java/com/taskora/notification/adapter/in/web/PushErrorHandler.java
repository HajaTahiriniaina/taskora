package com.taskora.notification.adapter.in.web;

import com.taskora.notification.domain.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Erreurs des routes push : 404 {@code Appareil introuvable.} (retrait inexistant, d'un autre ou
 * identifiant non canonique : le même), 5xx {@code Erreur interne du serveur.}, sans trace ni
 * message d'exception.
 */
@RestControllerAdvice(assignableTypes = PushController.class)
public class PushErrorHandler {
  private static final Logger LOG = LoggerFactory.getLogger(PushErrorHandler.class);

  /** Message du 404 des appareils. */
  static final String DEVICE_NOT_FOUND = "Appareil introuvable.";

  /**
   * Appareil introuvable.
   *
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(ResourceNotFoundException.class)
  public void notFound(HttpServletResponse response) throws IOException {
    JsonResponses.error(response, 404, DEVICE_NOT_FOUND);
  }

  /**
   * Toute autre erreur : 500 sans détail.
   *
   * @param e erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(Exception.class)
  public void internal(Exception e, HttpServletResponse response) throws IOException {
    LOG.error("unhandled error class={}", e.getClass().getName());
    if (!response.isCommitted()) {
      JsonResponses.error(response, 500, JsonResponses.INTERNAL);
    }
  }
}
