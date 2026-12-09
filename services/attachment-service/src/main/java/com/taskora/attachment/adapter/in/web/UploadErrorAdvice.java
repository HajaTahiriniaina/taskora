package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.out.StorageUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Erreurs de {@code /uploads} : la page 500 de Symfony, sans détail ; le journal ne porte ni clé,
 * ni nom, ni URL.
 */
@RestControllerAdvice(assignableTypes = UploadDeliveryController.class)
public class UploadErrorAdvice {
  private static final Logger LOG = LoggerFactory.getLogger(UploadErrorAdvice.class);

  /**
   * Stockage indisponible : 500.
   *
   * @param e erreur du stockage
   * @param request requête
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(StorageUnavailableException.class)
  public void storage(
      StorageUnavailableException e, HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    LOG.warn("operation={} keyCount={} errorCode={}", e.operation(), e.keyCount(), e.errorCode());
    page(request, response);
  }

  /**
   * Toute autre erreur : 500.
   *
   * @param e erreur
   * @param request requête
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(Exception.class)
  public void internal(Exception e, HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    LOG.error("unhandled error class={}", e.getClass().getName());
    page(request, response);
  }

  private static void page(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    if (!response.isCommitted()) {
      WebErrors.html(response, 500, "HEAD".equals(request.getMethod()));
    }
  }
}
