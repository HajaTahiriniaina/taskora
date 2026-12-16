package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.AuthenticatedUser;
import com.taskora.attachment.application.port.in.UploadCardAttachmentUseCase;
import com.taskora.attachment.application.port.in.UploadRichTextFileUseCase;
import com.taskora.attachment.domain.model.AttachmentView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/cards/{id}/attachments} et {@code POST /api/uploads}. Le corps n'est lu qu'après
 * l'authentification, l'identifiant, l'accès et la prise d'une place de téléversement ; le fichier
 * temporaire est supprimé en sortie.
 */
@RestController
public class UploadAttachmentController {
  private final UploadCardAttachmentUseCase cardUpload;
  private final UploadRichTextFileUseCase richTextUpload;
  private final UploadSlots slots;

  /**
   * Crée le contrôleur.
   *
   * @param cardUpload ajout d'une pièce jointe
   * @param richTextUpload fichier du texte riche
   * @param slots places de téléversement
   */
  public UploadAttachmentController(
      UploadCardAttachmentUseCase cardUpload,
      UploadRichTextFileUseCase richTextUpload,
      UploadSlots slots) {
    this.slots = slots;
    this.cardUpload = cardUpload;
    this.richTextUpload = richTextUpload;
  }

  /**
   * Joint un fichier à une carte.
   *
   * @param id identifiant brut de la carte
   * @param me appelant
   * @param request requête
   * @param response réponse
   * @throws IOException écriture de la réponse impossible
   */
  @PostMapping("/api/cards/{id}/attachments")
  public void attach(
      @PathVariable String id,
      @AuthenticationPrincipal AuthenticatedUser me,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    int cardId = PathIdConverter.parse(id);
    AttachmentView created;
    try (UploadSlots.Slot slot = slots.open();
        MultipartFileReceiver receiver = new MultipartFileReceiver()) {
      created =
          cardUpload.upload(
              me.id(),
              cardId,
              () -> {
                slot.take();
                return receiver.receive(request);
              });
    }
    JsonResponses.write(response, 201, AttachmentJson.write(created));
  }

  /**
   * Stocke un fichier du texte riche.
   *
   * @param request requête
   * @param response réponse
   * @throws IOException écriture de la réponse impossible
   */
  @PostMapping("/api/uploads")
  public void richText(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    UploadRichTextFileUseCase.RichTextUpload stored;
    try (UploadSlots.Slot slot = slots.open();
        MultipartFileReceiver receiver = new MultipartFileReceiver()) {
      slot.take();
      stored = richTextUpload.upload(receiver.receive(request));
    }
    Map<String, Object> json = new LinkedHashMap<>();
    json.put("url", stored.url());
    json.put("name", stored.name());
    json.put("mime", stored.mime());
    json.put("size", stored.size());
    json.put("image", stored.image());
    JsonResponses.write(response, 201, JsonResponses.encode(json));
  }

  /** Supprime les fichiers temporaires d'envoi et de miniature laissés par un arrêt brutal. */
  public static void purgeOrphanTemporaryFiles() {
    TemporaryFiles.purgeOrphans();
  }
}
