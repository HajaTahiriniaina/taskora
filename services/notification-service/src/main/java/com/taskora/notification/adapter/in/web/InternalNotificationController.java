package com.taskora.notification.adapter.in.web;

import com.taskora.notification.application.port.in.CreateNotificationsUseCase;
import com.taskora.notification.domain.model.NotificationRequestedRules;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /internal/notifications} (notification-service.internal.yaml), au contrat de Symfony
 * ; le secret est contrôlé avant, par {@code InternalSecretFilter}. Le corps est lu brut, quel que
 * soit son type de contenu, et décodé comme par {@code json_decode} : un corps vide, non UTF-8, non
 * objet ou à surrogat isolé donne 400 {@code JSON invalide.}. Tout autre chemin ou méthode de
 * {@code /internal/**}, et l'écriture encodée du chemin servi, donnent 404.
 */
@RestController
public class InternalNotificationController {
  private static final Logger LOG = LoggerFactory.getLogger(InternalNotificationController.class);
  private static final String PATH = "/internal/notifications";
  private static final String OTHER_PATHS = "/internal/**";
  private static final int MAX_BODY = 1 << 20;
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

  private final CreateNotificationsUseCase create;

  /**
   * Corps {@code {"created": n}}.
   *
   * @param created nombre de notifications créées
   */
  public record Created(int created) {}

  /**
   * Crée le contrôleur.
   *
   * @param create création des notifications
   */
  public InternalNotificationController(CreateNotificationsUseCase create) {
    this.create = create;
  }

  /**
   * {@code POST /internal/notifications}.
   *
   * @param request requête
   * @param response réponse
   * @return {@code {"created": n}}, ou 400
   * @throws IOException lecture ou écriture impossible
   */
  @PostMapping(PATH)
  public @Nullable ResponseEntity<Created> create(
      HttpServletRequest request, HttpServletResponse response) throws IOException {
    if (!request.getRequestURI().equals(request.getContextPath() + PATH)) {
      JsonResponses.error(response, 404, JsonResponses.NOT_FOUND);
      return null;
    }
    return switch (NotificationRequestedRules.validate(decode(request))) {
      case NotificationRequestedRules.Rejected rejected -> {
        JsonResponses.error(response, 400, rejected.message());
        yield null;
      }
      case NotificationRequestedRules.Accepted accepted ->
          ResponseEntity.ok()
              .contentType(MediaType.APPLICATION_JSON)
              .header(HttpHeaders.CACHE_CONTROL, JsonResponses.NO_CACHE)
              .body(new Created(create.create(accepted)));
    };
  }

  /**
   * Reste de {@code /internal/**}, méthodes de lecture : 404.
   *
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @RequestMapping(
      path = OTHER_PATHS,
      method = {RequestMethod.GET, RequestMethod.HEAD, RequestMethod.OPTIONS, RequestMethod.TRACE})
  public void unknownRead(HttpServletResponse response) throws IOException {
    notFound(response);
  }

  /**
   * Reste de {@code /internal/**}, méthodes d'écriture : 404.
   *
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @RequestMapping(
      path = OTHER_PATHS,
      method = {RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
  public void unknownWrite(HttpServletResponse response) throws IOException {
    notFound(response);
  }

  private static void notFound(HttpServletResponse response) throws IOException {
    JsonResponses.error(response, 404, JsonResponses.NOT_FOUND);
  }

  /**
   * Toute erreur : 500 sans détail, que l'outbox de board rejoue.
   *
   * @param e erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @ExceptionHandler(Exception.class)
  public void internal(Exception e, HttpServletResponse response) throws IOException {
    LOG.error("unhandled error class={}", e.getClass().getName());
    if (!response.isCommitted()) {
      JsonResponses.error(response, 500, JsonResponses.INTERNAL);
    }
  }

  /** Corps décodé, ou nul s'il n'est pas un JSON que PHP accepterait. */
  private static @Nullable Object decode(HttpServletRequest request) throws IOException {
    byte[] raw = request.getInputStream().readNBytes(MAX_BODY + 1);
    if (raw.length > MAX_BODY) {
      return null;
    }
    try {
      // Décodage strict : Jackson laisse passer certaines séquences UTF-8 invalides.
      String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
      if (text.startsWith("\uFEFF")) {
        return null;
      }
      Object body = JSON.readValue(text, Object.class);
      return wellFormed(body) ? body : null;
    } catch (CharacterCodingException | JacksonException e) {
      return null;
    }
  }

  /** Aucune chaîne (clé ou valeur) ne porte de surrogat isolé. */
  private static boolean wellFormed(@Nullable Object value) {
    if (value instanceof String text) {
      return text.codePoints()
          .noneMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE);
    }
    if (value instanceof List<?> list) {
      return list.stream().allMatch(InternalNotificationController::wellFormed);
    }
    if (value instanceof Map<?, ?> map) {
      return map.entrySet().stream()
          .allMatch(e -> wellFormed(e.getKey()) && wellFormed(e.getValue()));
    }
    return true;
  }
}
