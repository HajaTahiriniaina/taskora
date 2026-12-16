package com.taskora.notification.adapter.in.web;

import com.taskora.notification.application.port.in.AuthenticatedUser;
import com.taskora.notification.application.port.in.GetPushConfigQuery;
import com.taskora.notification.application.port.in.PushConfigView;
import com.taskora.notification.application.port.in.RemoveDeviceUseCase;
import com.taskora.notification.application.port.in.SendTestPushUseCase;
import com.taskora.notification.application.port.in.SubscribeUseCase;
import com.taskora.notification.application.port.in.TestPushOutcome;
import com.taskora.notification.application.port.in.UnsubscribeUseCase;
import com.taskora.notification.domain.exception.ResourceNotFoundException;
import com.taskora.notification.domain.model.SubscriptionRules;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Les cinq routes de T2 ({@code ^/api/push(/.*)?$}). L'authentification précède la lecture du corps
 * et le contrôle de l'identifiant ; un corps vide vaut {@code {}}, un corps qui n'est pas un objet
 * JSON donne 400 {@code JSON invalide.} (U13).
 */
@RestController
@RequestMapping("/api/push")
public class PushController {
  private static final int MAX_BODY = 1 << 20;
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

  private static final String INVALID_JSON = "JSON invalide.";
  private static final String NOT_SUBSCRIBED = "Ce navigateur n’est pas abonné aux notifications.";
  private static final String REFUSED =
      "Le service de notification du navigateur a refusé le message.";

  private final GetPushConfigQuery config;
  private final SubscribeUseCase subscribe;
  private final UnsubscribeUseCase unsubscribe;
  private final RemoveDeviceUseCase remove;
  private final SendTestPushUseCase test;

  /**
   * Corps {@code {"id": n}}.
   *
   * @param id identifiant de l'abonnement
   */
  public record IdOnly(int id) {}

  /**
   * Corps {@code {"sent": true}}.
   *
   * @param sent toujours vrai
   */
  public record Sent(boolean sent) {}

  /**
   * Crée le contrôleur.
   *
   * @param config configuration et appareils
   * @param subscribe abonnement
   * @param unsubscribe désabonnement
   * @param remove retrait d'un appareil
   * @param test notification de test
   */
  public PushController(
      GetPushConfigQuery config,
      SubscribeUseCase subscribe,
      UnsubscribeUseCase unsubscribe,
      RemoveDeviceUseCase remove,
      SendTestPushUseCase test) {
    this.config = config;
    this.subscribe = subscribe;
    this.unsubscribe = unsubscribe;
    this.remove = remove;
    this.test = test;
  }

  /**
   * {@code GET /api/push}.
   *
   * @param me appelant
   * @return configuration et appareils
   */
  @GetMapping
  public ResponseEntity<PushConfigView> config(@AuthenticationPrincipal AuthenticatedUser me) {
    return json(HttpStatus.OK, config.getPushConfig(me.id()));
  }

  /**
   * {@code POST /api/push/subscriptions}.
   *
   * @param request requête
   * @param me appelant
   * @return identifiant de l'abonnement, ou 400
   * @throws IOException lecture du corps impossible
   */
  @PostMapping("/subscriptions")
  public ResponseEntity<?> subscribe(
      HttpServletRequest request, @AuthenticationPrincipal AuthenticatedUser me)
      throws IOException {
    Object body = decode(request);
    SubscriptionRules.Outcome outcome = SubscriptionRules.subscribe(body);
    if (outcome instanceof SubscriptionRules.Rejected rejected) {
      return error(HttpStatus.BAD_REQUEST, rejected.message());
    }
    SubscriptionRules.Accepted ok = (SubscriptionRules.Accepted) outcome;
    int id = subscribe.subscribe(me.id(), ok.endpoint(), ok.p256dh(), ok.auth(), ok.device());
    return json(HttpStatus.CREATED, new IdOnly(id));
  }

  /**
   * {@code DELETE /api/push/subscriptions}.
   *
   * @param request requête
   * @param me appelant
   * @return 204 toujours, sauf corps qui n'est pas un objet JSON
   * @throws IOException lecture du corps impossible
   */
  @DeleteMapping("/subscriptions")
  public ResponseEntity<?> unsubscribe(
      HttpServletRequest request, @AuthenticationPrincipal AuthenticatedUser me)
      throws IOException {
    if (!(decode(request) instanceof Map<?, ?> body)) {
      return error(HttpStatus.BAD_REQUEST, INVALID_JSON);
    }
    unsubscribe.unsubscribe(me.id(), SubscriptionRules.endpointOf(strings(body)));
    return noContent();
  }

  /**
   * {@code DELETE /api/push/devices/{id}}.
   *
   * @param id identifiant brut
   * @param me appelant
   * @return 204, ou 404 {@code Appareil introuvable.}
   */
  @DeleteMapping("/devices/{id}")
  public ResponseEntity<?> removeDevice(
      @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser me) {
    int deviceId = PathIdConverter.parse(id);
    if (!remove.removeDevice(me.id(), deviceId)) {
      throw new ResourceNotFoundException();
    }
    return noContent();
  }

  /**
   * {@code POST /api/push/test}.
   *
   * @param request requête
   * @param me appelant
   * @return {@code {"sent": true}}, 404 ou 400
   * @throws IOException lecture du corps impossible
   */
  @PostMapping("/test")
  public ResponseEntity<?> sendTest(
      HttpServletRequest request, @AuthenticationPrincipal AuthenticatedUser me)
      throws IOException {
    if (!(decode(request) instanceof Map<?, ?> body)) {
      return error(HttpStatus.BAD_REQUEST, INVALID_JSON);
    }
    TestPushOutcome outcome = test.sendTest(me.id(), SubscriptionRules.endpointOf(strings(body)));
    return switch (outcome) {
      case SENT -> json(HttpStatus.OK, new Sent(true));
      case NOT_SUBSCRIBED -> error(HttpStatus.NOT_FOUND, NOT_SUBSCRIBED);
      case REFUSED -> error(HttpStatus.BAD_REQUEST, REFUSED);
    };
  }

  /** Corps vide : table vide ; JSON mal formé : valeur refusée (non objet) par les règles. */
  private static @Nullable Object decode(HttpServletRequest request) throws IOException {
    byte[] raw = request.getInputStream().readNBytes(MAX_BODY + 1);
    if (raw.length == 0) {
      return Map.of();
    }
    if (raw.length > MAX_BODY) {
      return INVALID_JSON;
    }
    try {
      return JSON.readValue(raw, Object.class);
    } catch (JacksonException e) {
      return INVALID_JSON;
    }
  }

  private static Map<String, Object> strings(Map<?, ?> body) {
    Map<String, Object> copy = new LinkedHashMap<>();
    body.forEach((key, value) -> {
      if (key instanceof String name && value != null) {
        copy.put(name, value);
      }
    });
    return copy;
  }

  private static <T> ResponseEntity<T> json(HttpStatus status, T body) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_JSON)
        .header(HttpHeaders.CACHE_CONTROL, JsonResponses.NO_CACHE)
        .body(body);
  }

  private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
    return json(status, Map.of("error", message));
  }

  private static ResponseEntity<Void> noContent() {
    return ResponseEntity.noContent()
        .header(HttpHeaders.CACHE_CONTROL, JsonResponses.NO_CACHE)
        .build();
  }
}
