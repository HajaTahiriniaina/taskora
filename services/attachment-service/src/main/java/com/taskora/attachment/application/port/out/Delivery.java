package com.taskora.attachment.application.port.out;

import java.net.URI;
import java.nio.file.Path;

/** Diffusion d'un objet (A-ATT-2 point 1). */
public sealed interface Delivery {
  /**
   * Redirection (S3) : 302 présignée ou 301 publique.
   *
   * @param status 301 ou 302
   * @param location cible
   * @param cacheControl en-tête {@code Cache-Control}
   */
  record Redirect(int status, URI location, String cacheControl) implements Delivery {}

  /**
   * Fichier local servi par le service.
   *
   * @param path fichier
   * @param contentType type forcé
   * @param contentDisposition en-tête {@code Content-Disposition}
   * @param cacheControl en-tête {@code Cache-Control}
   */
  record LocalFile(Path path, String contentType, String contentDisposition, String cacheControl)
      implements Delivery {}
}
