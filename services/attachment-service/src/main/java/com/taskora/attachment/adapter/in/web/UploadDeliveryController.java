package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.DeliverUploadUseCase;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.StorageKey;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET|HEAD /uploads/{clé}} (A-ATT-13) : publique, sans JWT. La clé est lue dans l'URI
 * <b>brute</b> (jamais le chemin décodé de Spring), décodée comme {@code rawurldecode} puis soumise
 * au motif strict avant toute requête SQL ou accès au stockage.
 */
@RestController
public class UploadDeliveryController {
  private static final String PREFIX = "/uploads/";

  private final DeliverUploadUseCase useCase;
  private final UploadResponder responder;

  /**
   * Crée le contrôleur.
   *
   * @param useCase diffusion
   * @param responder traduction en réponse HTTP
   */
  public UploadDeliveryController(DeliverUploadUseCase useCase, UploadResponder responder) {
    this.useCase = useCase;
    this.responder = responder;
  }

  /**
   * Diffuse un fichier public.
   *
   * @param request requête
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @RequestMapping(
      value = "/uploads/**",
      method = {RequestMethod.GET, RequestMethod.HEAD})
  public void deliver(HttpServletRequest request, HttpServletResponse response) throws IOException {
    String uri = request.getRequestURI();
    Optional<String> key =
        uri.startsWith(PREFIX)
            ? KeyPattern.fromRawPath(uri.substring(PREFIX.length()))
            : Optional.empty();
    if (key.isEmpty()) {
      WebErrors.html(response, 404, "HEAD".equals(request.getMethod()));
      return;
    }
    responder.respond(
        request, response, useCase.deliver(StorageKey.of(key.get()), request.getQueryString()));
  }
}
