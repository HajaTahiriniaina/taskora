package com.taskora.notification.application.tx;

import com.taskora.notification.application.port.in.SubscribeUseCase;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.domain.model.EndpointHash;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Abonnement d'un navigateur en <b>une</b> transaction (N-ADR-2 point 2, EN7) : {@code UPDATE} de
 * l'empreinte connue, sinon {@code INSERT} (une insertion concurrente validée entre-temps : {@code
 * UPDATE} rejoué une fois), puis lecture de l'identifiant. Jamais d'{@code ON DUPLICATE KEY}. Les
 * conflits d'interblocage rejouent la transaction entière (adaptateur de l'unité de travail).
 */
public final class SubscribeTransactions implements SubscribeUseCase {
  private final UnitOfWorkPort unitOfWork;
  private final PushSubscriptionPort subscriptions;
  private final LegacyClockPort clock;

  /**
   * Crée le point d'ouverture.
   *
   * @param unitOfWork unité de travail de la base
   * @param subscriptions abonnements
   * @param clock heure murale de Paris
   */
  public SubscribeTransactions(
      UnitOfWorkPort unitOfWork, PushSubscriptionPort subscriptions, LegacyClockPort clock) {
    this.unitOfWork = unitOfWork;
    this.subscriptions = subscriptions;
    this.clock = clock;
  }

  @Override
  public int subscribe(
      long userId, String endpoint, String p256dh, String auth, @Nullable String device) {
    String hash = EndpointHash.of(endpoint);
    return unitOfWork.inTransaction(() -> {
      boolean known = subscriptions.reattach(hash, userId, p256dh, auth, device);
      if (!known
          && !subscriptions.insert(userId, endpoint, hash, p256dh, auth, device, clock.nowWall())
          && !subscriptions.reattach(hash, userId, p256dh, auth, device)) {
        throw new IllegalStateException("abonnement introuvable après conflit");
      }
      return subscriptions.idOf(hash);
    });
  }
}
