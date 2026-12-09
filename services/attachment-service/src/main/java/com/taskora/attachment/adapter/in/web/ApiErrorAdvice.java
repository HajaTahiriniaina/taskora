package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.adapter.in.web.security.LexikAuthenticationEntryPoint;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.exception.AttachmentDomainException;
import com.taskora.attachment.domain.exception.TokenRejectedException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Format unique des erreurs de {@code /api} (A4) : {@code {"error": <message exact>}} encodé comme
 * {@code JsonResponse} de Symfony. Un 5xx ne porte ni trace ni message d'exception.
 */
@RestControllerAdvice(assignableTypes = AttachmentContentController.class)
public class ApiErrorAdvice {
  private static final Logger LOG = LoggerFactory.getLogger(ApiErrorAdvice.class);

  /**
   * Inexistant, non-membre ou corbeille : 404 avec le message du contrat.
   *
   * @param e refus métier
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(AttachmentDomainException.class)
  public void domain(AttachmentDomainException e, HttpServletResponse response) throws IOException {
    if (e instanceof TokenRejectedException rejected) {
      new LexikAuthenticationEntryPoint().write(response, rejected.rejection().message());
      return;
    }
    if (!response.isCommitted()) {
      String message = e.getMessage();
      WebErrors.json(response, 404, message == null ? WebErrors.NOT_FOUND : message);
    }
  }

  /**
   * Stockage indisponible : 500, journal sans clé ni URL.
   *
   * @param e erreur du stockage
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(StorageUnavailableException.class)
  public void storage(StorageUnavailableException e, HttpServletResponse response)
      throws IOException {
    LOG.warn("operation={} keyCount={} errorCode={}", e.operation(), e.keyCount(), e.errorCode());
    if (!response.isCommitted()) {
      WebErrors.json(response, 500, WebErrors.INTERNAL);
    }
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
      WebErrors.json(response, 500, WebErrors.INTERNAL);
    }
  }
}
