package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.AuthenticatedUser;
import com.taskora.attachment.application.port.in.ListCardAttachmentsUseCase;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.stream.Collectors;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET|HEAD /api/cards/{id}/attachments}. */
@RestController
public class ListAttachmentsController {
  private final ListCardAttachmentsUseCase useCase;

  /**
   * Crée le contrôleur.
   *
   * @param useCase liste
   */
  public ListAttachmentsController(ListCardAttachmentsUseCase useCase) {
    this.useCase = useCase;
  }

  /**
   * Liste les pièces jointes d'une carte.
   *
   * @param id identifiant brut de la carte
   * @param me appelant
   * @param response réponse
   * @throws IOException écriture de la réponse impossible
   */
  @RequestMapping(
      value = "/api/cards/{id}/attachments",
      method = {RequestMethod.GET, RequestMethod.HEAD})
  public void list(
      @PathVariable String id,
      @AuthenticationPrincipal AuthenticatedUser me,
      HttpServletResponse response)
      throws IOException {
    String json =
        useCase.list(me.id(), PathIdConverter.parse(id)).stream()
            .map(AttachmentJson::write)
            .collect(Collectors.joining(",", "[", "]"));
    JsonResponses.write(response, 200, json);
  }
}
