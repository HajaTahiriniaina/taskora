package com.taskora.notification.adapter.in.web;

import com.taskora.notification.domain.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Erreurs des routes de notifications (A4) : 404 {@code Ressource introuvable.}, 5xx {@code Erreur
 * interne du serveur.}, sans trace ni message d'exception. Le 405 est rendu avant
 * l'authentification par {@link NotificationRouteFilter}.
 */
@RestControllerAdvice(assignableTypes = NotificationController.class)
public class ApiErrorHandler {
  private static final Logger LOG = LoggerFactory.getLogger(ApiErrorHandler.class);

  /**
   * Inexistante, d'un autre compte ou identifiant non canonique : le même 404.
   *
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(ResourceNotFoundException.class)
  public void notFound(HttpServletResponse response) throws IOException {
    JsonResponses.error(response, 404, JsonResponses.NOT_FOUND);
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
