package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.AuthenticatedUser;
import com.taskora.attachment.application.port.in.GetAttachmentPreviewUseCase;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET|HEAD /api/attachments/{id}/preview} : URL de l'aperçu PDF. {@code HEAD} passe par le
 * même cas d'utilisation (conversion comprise) ; le conteneur retire le corps.
 */
@RestController
public class AttachmentPreviewController {
  private final GetAttachmentPreviewUseCase useCase;

  /**
   * Crée le contrôleur.
   *
   * @param useCase aperçu
   */
  public AttachmentPreviewController(GetAttachmentPreviewUseCase useCase) {
    this.useCase = useCase;
  }

  /**
   * Rend l'URL de l'aperçu d'une pièce jointe.
   *
   * @param id identifiant brut
   * @param me appelant authentifié
   * @param response réponse
   * @throws IOException écriture de la réponse impossible
   */
  @RequestMapping(
      value = "/api/attachments/{id}/preview",
      method = {RequestMethod.GET, RequestMethod.HEAD})
  public void preview(
      @PathVariable String id,
      @AuthenticationPrincipal AuthenticatedUser me,
      HttpServletResponse response)
      throws IOException {
    String key = useCase.preview(me.id(), PathIdConverter.parse(id));
    JsonResponses.write(
        response,
        200,
        new String(
            JsonResponseBody.encode(Map.of("url", "/uploads/" + key)), StandardCharsets.UTF_8));
  }
}
