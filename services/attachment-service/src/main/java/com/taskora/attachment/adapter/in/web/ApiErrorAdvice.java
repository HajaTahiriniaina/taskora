package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.GetAttachmentPreviewUseCase;
import com.taskora.attachment.application.port.out.ConversionFailedException;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.exception.AttachmentDomainException;
import com.taskora.attachment.domain.exception.ForbiddenOperationException;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import com.taskora.attachment.domain.exception.TokenRejectedException;
import com.taskora.attachment.domain.exception.UnsupportedPreviewTypeException;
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
@RestControllerAdvice(
    assignableTypes = {
      AttachmentContentController.class,
      AttachmentPreviewController.class,
      ListAttachmentsController.class,
      UploadAttachmentController.class,
      RenameDeleteAttachmentController.class
    })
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
      WebErrors.unauthorized(response, rejected.rejection().message());
      return;
    }
    if (!response.isCommitted()) {
      String message = e.getMessage();
      WebErrors.json(response, status(e), message == null ? WebErrors.NOT_FOUND : message);
    }
  }

  private static int status(AttachmentDomainException e) {
    return switch (e) {
      case InvalidRequestException _ -> 400;
      case ForbiddenOperationException _ -> 403;
      case UnsupportedPreviewTypeException _ -> 422;
      default -> 404;
    };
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
   * Aucune place de téléversement dans le délai : 503 (DV-17).
   *
   * @param e saturation
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(UploadSlots.Unavailable.class)
  void saturated(UploadSlots.Unavailable e, HttpServletResponse response) throws IOException {
    if (!response.isCommitted()) {
      WebErrors.json(response, 503, WebErrors.INTERNAL);
    }
  }

  /**
   * Aucune place de conversion dans le délai : 503 (DV-26).
   *
   * @param e saturation
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(GetAttachmentPreviewUseCase.SlotUnavailableException.class)
  void conversionSaturated(
      GetAttachmentPreviewUseCase.SlotUnavailableException e, HttpServletResponse response)
      throws IOException {
    if (!response.isCommitted()) {
      WebErrors.json(response, 503, WebErrors.INTERNAL);
    }
  }

  /**
   * Conversion en échec : 502 au message du contrat (DV-23). La cause, journalisée sans détail par
   * l'adaptateur, ne sort pas.
   *
   * @param e échec de conversion
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(ConversionFailedException.class)
  void conversion(ConversionFailedException e, HttpServletResponse response) throws IOException {
    if (!response.isCommitted()) {
      WebErrors.json(
          response, 502, "La conversion du document a échoué. Téléchargez-le pour l’ouvrir.");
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
