package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.AttachmentContent;
import com.taskora.attachment.application.port.in.AuthenticatedUser;
import com.taskora.attachment.application.port.in.ReadAttachmentContentUseCase;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET|HEAD /api/attachments/{id}/content} (A-ATT-14) : octets bruts pour les visionneuses.
 * L'authentification précède le contrôle de l'identifiant (E12), l'accès précède le stockage.
 */
@RestController
public class AttachmentContentController {
  private final ReadAttachmentContentUseCase useCase;
  private final ContentResponder responder;

  /**
   * Crée le contrôleur.
   *
   * @param useCase lecture du contenu
   * @param responder écriture de la réponse
   */
  public AttachmentContentController(
      ReadAttachmentContentUseCase useCase, ContentResponder responder) {
    this.useCase = useCase;
    this.responder = responder;
  }

  /**
   * Diffuse les octets d'une pièce jointe.
   *
   * @param id identifiant brut
   * @param me appelant authentifié
   * @param request requête
   * @param response réponse
   * @throws IOException échec d'écriture avant les en-têtes
   */
  @RequestMapping(
      value = "/api/attachments/{id}/content",
      method = {RequestMethod.GET, RequestMethod.HEAD})
  public void content(
      @PathVariable String id,
      @AuthenticationPrincipal AuthenticatedUser me,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    int attachmentId = PathIdConverter.parse(id);
    boolean head = "HEAD".equals(request.getMethod());
    try (AttachmentContent content = useCase.read(me.id(), attachmentId, head)) {
      responder.respond(response, content);
    }
  }
}
