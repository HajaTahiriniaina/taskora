package com.taskora.attachment.application.port.in;

import java.net.URI;
import java.nio.file.Path;

/** Résultat de {@link DeliverUploadUseCase} (A-ATT-13 point 4). Squelette de T1. */
public sealed interface UploadDelivery {
  /**
   * Redirection S3.
   *
   * @param status 301 ou 302
   * @param location cible
   * @param cacheControl en-tête brut du port (non trié)
   */
  record Redirect(int status, URI location, String cacheControl) implements UploadDelivery {}

  /**
   * Fichier local à servir.
   *
   * @param path chemin réel contrôlé
   * @param contentType type forcé
   * @param contentDisposition en-tête {@code Content-Disposition}
   * @param cacheControl en-tête brut du port (non trié)
   */
  record LocalFile(Path path, String contentType, String contentDisposition, String cacheControl)
      implements UploadDelivery {}

  /** Objet absent : 404 HTML. */
  record NotFound() implements UploadDelivery {}

  /** {@code download} invalide : 400 HTML. */
  record BadRequest() implements UploadDelivery {}

  /** Nom refusé par {@code Content-Disposition} (AF31) : 500 HTML. */
  record ServerError() implements UploadDelivery {}
}
