package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.EnsureThumbnailUseCase;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /internal/attachments/{id}/thumbnail} (T4), au contrat de Symfony. */
@RestController
public class InternalThumbnailController {
  private final EnsureThumbnailUseCase thumbnails;

  /**
   * Crée le contrôleur.
   *
   * @param useCase miniature
   */
  public InternalThumbnailController(EnsureThumbnailUseCase useCase) {
    this.thumbnails = useCase;
  }

  /**
   * Miniature.
   *
   * @param id identifiant brut du chemin (DV-12)
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @PostMapping("/internal/attachments/{id}/thumbnail")
  public void ensure(@PathVariable("id") String id, HttpServletResponse response)
      throws IOException {
    String key = thumbnails.ensure(PathIdConverter.parse(id)).orElse(null);
    JsonResponses.write(
        response, 200, JsonResponses.encode(Collections.singletonMap("thumbKey", key)));
  }
}
