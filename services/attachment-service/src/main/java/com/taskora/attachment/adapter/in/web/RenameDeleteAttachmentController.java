package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.AuthenticatedUser;
import com.taskora.attachment.application.port.in.DeleteAttachmentUseCase;
import com.taskora.attachment.application.port.in.RenameAttachmentUseCase;
import com.taskora.attachment.domain.exception.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/** {@code PATCH|DELETE /api/attachments/{id}}. */
@RestController
public class RenameDeleteAttachmentController {
  private static final int MAX_BODY = 8 * 1024 * 1024;
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final RenameAttachmentUseCase renameUseCase;
  private final DeleteAttachmentUseCase deleteUseCase;

  /**
   * Crée le contrôleur.
   *
   * @param renameUseCase renommage
   * @param deleteUseCase suppression
   */
  public RenameDeleteAttachmentController(
      RenameAttachmentUseCase renameUseCase, DeleteAttachmentUseCase deleteUseCase) {
    this.renameUseCase = renameUseCase;
    this.deleteUseCase = deleteUseCase;
  }

  /**
   * Renomme une pièce jointe ; le corps n'est lu qu'après l'accès et la garde.
   *
   * @param id identifiant brut
   * @param me appelant
   * @param request requête
   * @param response réponse
   * @throws IOException écriture de la réponse impossible
   */
  @PatchMapping("/api/attachments/{id}")
  public void rename(
      @PathVariable String id,
      @AuthenticationPrincipal AuthenticatedUser me,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    JsonResponses.write(
        response,
        200,
        AttachmentJson.write(
            renameUseCase.rename(me.id(), PathIdConverter.parse(id), () -> name(request))));
  }

  /**
   * Supprime une pièce jointe.
   *
   * @param id identifiant brut
   * @param me appelant
   * @param response réponse
   */
  @DeleteMapping("/api/attachments/{id}")
  public void delete(
      @PathVariable String id,
      @AuthenticationPrincipal AuthenticatedUser me,
      HttpServletResponse response) {
    deleteUseCase.delete(me.id(), PathIdConverter.parse(id));
    response.setStatus(204);
    response.setHeader("Cache-Control", "no-cache, private");
  }

  /** {@code ApiController::body} puis {@code $data['name'] ?? null}. */
  private static @Nullable Object name(HttpServletRequest request) {
    Object data;
    try {
      byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
      if (body.length == 0) {
        return null;
      }
      if (body.length > MAX_BODY) {
        throw invalid();
      }
      data = JSON.readValue(body, Object.class);
      if (containsLoneSurrogate(body)) {
        throw invalid();
      }
    } catch (IOException | JacksonException e) {
      throw invalid();
    }
    return switch (data) {
      case Map<?, ?> map -> map.get("name");
      case List<?> _ -> null;
      case null, default -> throw invalid();
    };
  }

  /**
   * {@code json_decode} refuse un substitut UTF-16 isolé ({@code JSON_ERROR_UTF16}), Jackson
   * l'accepte. Parcours des jetons : clés comprises, et valeurs d'une clé en double.
   */
  private static boolean containsLoneSurrogate(byte[] body) {
    try (JsonParser parser = JSON.createParser(body)) {
      for (JsonToken token = parser.nextToken(); token != null; token = parser.nextToken()) {
        if ((token == JsonToken.VALUE_STRING || token == JsonToken.PROPERTY_NAME)
            && parser.getString().codePoints().anyMatch(c -> c >= 0xD800 && c <= 0xDFFF)) {
          return true;
        }
      }
      return false;
    }
  }

  private static InvalidRequestException invalid() {
    return new InvalidRequestException(InvalidRequestException.INVALID_JSON);
  }
}
