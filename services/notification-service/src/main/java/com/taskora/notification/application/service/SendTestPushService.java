package com.taskora.notification.application.service;

import com.taskora.notification.application.port.in.SendTestPushUseCase;
import com.taskora.notification.application.port.in.TestPushOutcome;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.domain.model.EndpointHash;
import com.taskora.notification.domain.model.PushPayload;
import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * Notification de test (N-ADR-12 point 6). Ordre : abonnement du compte (404), puis envoi synchrone
 * <b>hors transaction</b>. Sans clés VAPID, l'adaptateur d'envoi rend {@code NOT_CONFIGURED} sans
 * aucun appel réseau (N-DV-9, 400). Aucun journal ici : celui de l'adaptateur seul (R-N9).
 */
public final class SendTestPushService implements SendTestPushUseCase {
  private static final Duration TTL = Duration.ofSeconds(86_400);

  private final PushSubscriptionPort subscriptions;
  private final PushGatewayPort gateway;
  private final LegacyClockPort clock;

  /**
   * Crée le service.
   *
   * @param subscriptions abonnements
   * @param gateway envoi Web Push
   * @param clock heure murale de Paris
   */
  public SendTestPushService(
      PushSubscriptionPort subscriptions, PushGatewayPort gateway, LegacyClockPort clock) {
    this.subscriptions = subscriptions;
    this.gateway = gateway;
    this.clock = clock;
  }

  @Override
  public TestPushOutcome sendTest(long userId, String endpoint) {
    if (endpoint.isEmpty()) {
      return TestPushOutcome.NOT_SUBSCRIBED;
    }
    Optional<PushTarget> found = subscriptions.findTarget(EndpointHash.of(endpoint), userId);
    if (found.isEmpty()) {
      return TestPushOutcome.NOT_SUBSCRIBED;
    }
    PushTarget target = found.get();
    byte[] payload = PushPayload.test().json().getBytes(StandardCharsets.UTF_8);
    PushResult result = gateway.send(target, payload, TTL, Urgency.NORMAL);
    if (result instanceof PushResult.Delivered) {
      subscriptions.recordSuccess(target.id(), clock.nowWall());
      return TestPushOutcome.SENT;
    }
    if (result instanceof PushResult.Expired) {
      subscriptions.delete(target.id());
    }
    return TestPushOutcome.REFUSED;
  }
}
