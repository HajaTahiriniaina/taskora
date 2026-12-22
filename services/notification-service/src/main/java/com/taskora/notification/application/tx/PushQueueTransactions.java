package com.taskora.notification.application.tx;

import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort.Child;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort.Claim;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort.Delivery;
import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Transactions de la file : réservation, puis finalisation après les envois (N-ADR-13 points 4 et
 * 5). Aucun appel réseau.
 */
public final class PushQueueTransactions {

  /** Sort de la ligne réservée. */
  public sealed interface Fate {}

  /** Ligne terminée. */
  public record Done() implements Fate {}

  /**
   * Ligne replanifiée sur place.
   *
   * @param attempts nombre de nouveaux essais
   * @param availableAt prochain essai
   * @param lastError code et hôte, ou nul
   */
  public record Again(int attempts, Instant availableAt, @Nullable String lastError)
      implements Fate {}

  /**
   * Échec définitif de la ligne.
   *
   * @param lastError code et hôte, ou motif
   */
  public record Failed(String lastError) implements Fate {}

  /**
   * Résultat des envois d'une ligne.
   *
   * @param fate sort de la ligne
   * @param children filles à créer
   * @param delivered abonnements servis
   * @param expired abonnements à supprimer
   */
  public record Settlement(
      Fate fate, List<Child> children, List<Long> delivered, List<Long> expired) {}

  private final UnitOfWorkPort unitOfWork;
  private final PushDeliveryQueuePort queue;
  private final PushSubscriptionPort subscriptions;
  private final LegacyClockPort clock;

  /**
   * Crée les transactions.
   *
   * @param unitOfWork transactions
   * @param queue file
   * @param subscriptions abonnements
   * @param clock heure murale de Paris
   */
  public PushQueueTransactions(
      UnitOfWorkPort unitOfWork,
      PushDeliveryQueuePort queue,
      PushSubscriptionPort subscriptions,
      LegacyClockPort clock) {
    this.unitOfWork = unitOfWork;
    this.queue = queue;
    this.subscriptions = subscriptions;
    this.clock = clock;
  }

  /**
   * Réserve un lot.
   *
   * @param now instant courant
   * @param lease durée du bail
   * @param limit taille maximale
   * @return lot et jeton
   */
  public Claim claim(Instant now, Duration lease, int limit) {
    return unitOfWork.inTransaction(() -> queue.claim(now, lease, limit));
  }

  /**
   * Finalise une ligne en une transaction. Les rapports d'abonnement sont des faits acquis ; la
   * file, elle, n'est pas écrite si le jeton est périmé.
   *
   * @param delivery ligne
   * @param token jeton de bail
   * @param settlement résultat
   */
  public void settle(Delivery delivery, Instant token, Settlement settlement) {
    unitOfWork.inTransaction(() -> {
      settlement.delivered().forEach(id -> subscriptions.recordSuccess(id, clock.nowWall()));
      settlement.expired().forEach(subscriptions::delete);
      boolean held =
          switch (settlement.fate()) {
            case Done() -> queue.complete(delivery.id(), token);
            case Again(int attempts, Instant availableAt, String lastError) ->
                queue.reschedule(delivery.id(), token, attempts, availableAt, lastError);
            case Failed(String lastError) -> queue.fail(delivery.id(), token, lastError);
          };
      if (held) {
        settlement.children().forEach(child -> queue.addChild(delivery, child));
      }
      return held;
    });
  }
}
