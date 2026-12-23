package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.EnsureThumbnailUseCase;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /internal/attachments/{id}/thumbnail} (T4). Squelette non câblé. */
@RestController
public class InternalThumbnailController {
  /**
   * Crée le contrôleur.
   *
   * @param useCase miniature
   */
  public InternalThumbnailController(EnsureThumbnailUseCase useCase) {}

  /**
   * Miniature.
   *
   * @param id identifiant brut du chemin (DV-12)
   * @param response réponse
   */
  @PostMapping("/internal/attachments/{id}/thumbnail")
  public void ensure(@PathVariable("id") String id, HttpServletResponse response) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
