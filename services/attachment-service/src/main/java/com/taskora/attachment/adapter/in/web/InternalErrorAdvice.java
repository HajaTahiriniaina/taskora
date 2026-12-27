package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.exception.ImportKeyConflictException;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Erreurs JSON des endpoints internes (T4) : ni clé, ni message d'exception dans les journaux. */
@RestControllerAdvice(
    assignableTypes = {
      InternalStorageController.class,
      InternalThumbnailController.class,
      TrelloImportController.class
    })
public class InternalErrorAdvice {
  private static final Logger LOG = LoggerFactory.getLogger(InternalErrorAdvice.class);

  @ExceptionHandler(InvalidRequestException.class)
  void invalid(InvalidRequestException e, HttpServletResponse response) throws IOException {
    String message = e.getMessage();
    write(response, 400, message == null ? WebErrors.INTERNAL : message);
  }

  @ExceptionHandler(ResourceNotFoundException.class)
  void notFound(ResourceNotFoundException e, HttpServletResponse response) throws IOException {
    write(response, 404, WebErrors.NOT_FOUND);
  }

  @ExceptionHandler(ImportKeyConflictException.class)
  void conflict(ImportKeyConflictException e, HttpServletResponse response) throws IOException {
    String message = e.getMessage();
    write(response, 409, message == null ? WebErrors.INTERNAL : message);
  }

  @ExceptionHandler(TrelloImportForm.TooLarge.class)
  void tooLarge(TrelloImportForm.TooLarge e, HttpServletResponse response) throws IOException {
    write(response, 413, "Fichier trop volumineux.");
  }

  @ExceptionHandler(UploadSlots.Unavailable.class)
  void busy(UploadSlots.Unavailable e, HttpServletResponse response) throws IOException {
    write(response, 503, "Une autre copie est en cours.");
  }

  @ExceptionHandler(StorageUnavailableException.class)
  void storage(StorageUnavailableException e, HttpServletResponse response) throws IOException {
    LOG.warn("operation={} keyCount={} errorCode={}", e.operation(), e.keyCount(), e.errorCode());
    write(response, 500, WebErrors.INTERNAL);
  }

  @ExceptionHandler(Exception.class)
  void internal(Exception e, HttpServletResponse response) throws IOException {
    LOG.error("unhandled error class={}", e.getClass().getName());
    write(response, 500, WebErrors.INTERNAL);
  }

  private static void write(HttpServletResponse response, int status, String message)
      throws IOException {
    if (!response.isCommitted()) {
      WebErrors.json(response, status, message);
    }
  }
}
