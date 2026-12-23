package com.taskora.notification.application.service;

import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort.Child;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort.ChildStatus;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort.Claim;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort.Delivery;
import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.application.port.out.PushTargetQueryPort;
import com.taskora.notification.application.tx.PushQueueTransactions;
import com.taskora.notification.application.tx.PushQueueTransactions.Again;
import com.taskora.notification.application.tx.PushQueueTransactions.Done;
import com.taskora.notification.application.tx.PushQueueTransactions.Failed;
import com.taskora.notification.application.tx.PushQueueTransactions.Fate;
import com.taskora.notification.application.tx.PushQueueTransactions.Settlement;
import com.taskora.notification.domain.model.EndpointAllowlist;
import com.taskora.notification.domain.model.PhpParseUrl;
import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushRetryPolicy;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Un passage du relais (N-ADR-13 points 4 à 7) : réservation, envois hors de toute transaction,
 * puis finalisation ligne par ligne. Les envois de tous les passages simultanés se partagent
 * {@value #MAX_SENDS} places. Une instance par processus. Aucun journal ici : ni charge ni adresse.
 */
public final class PushRelayService implements DeliverPendingPushUseCase {
  private static final Duration LEASE = Duration.ofSeconds(30);
  private static final Duration LAST_START = Duration.ofSeconds(17);
  private static final int BATCH = 50;
  private static final int MAX_SENDS = 6;
  private static final int MAX_ERROR_LENGTH = 255;
  private static final String EXPIRED_ROW = "expired";

  /** Issue pour un appareil visé. */
  private sealed interface Outcome {}

  /** L'appareil n'existe plus ou appartient à un autre compte : rien n'est envoyé. */
  private record Gone() implements Outcome {}

  /** Trop tard dans le bail pour commencer l'envoi. */
  private record Late() implements Outcome {}

  private record Sent(PushResult result, Instant at, String error) implements Outcome {}

  private record Attempt(long subscriptionId, Future<Outcome> outcome) {}

  private final PushQueueTransactions transactions;
  private final PushTargetQueryPort targets;
  private final PushGatewayPort gateway;
  private final Clock clock;
  private final Semaphore places = new Semaphore(MAX_SENDS, true);

  /**
   * Crée le relais.
   *
   * @param transactions transactions de la file
   * @param targets appareils visés
   * @param gateway envoi Web Push
   * @param clock horloge
   */
  public PushRelayService(
      PushQueueTransactions transactions,
      PushTargetQueryPort targets,
      PushGatewayPort gateway,
      Clock clock) {
    this.transactions = transactions;
    this.targets = targets;
    this.gateway = gateway;
    this.clock = clock;
  }

  @Override
  public int deliverDue() {
    Instant claimedAt = now();
    Claim claim = transactions.claim(claimedAt, LEASE, BATCH);
    if (claim.deliveries().isEmpty()) {
      return 0;
    }
    Instant lastStart = claimedAt.plus(LAST_START);
    // Les cibles sont toutes lues avant le premier envoi.
    List<List<Long>> wanted = claim.deliveries().stream().map(this::wanted).toList();
    try (ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
      List<List<Attempt>> attempts = new ArrayList<>();
      for (int i = 0; i < wanted.size(); i++) {
        Delivery delivery = claim.deliveries().get(i);
        attempts.add(
            wanted.get(i).stream()
                .map(id -> new Attempt(id, senders.submit(() -> attempt(delivery, id, lastStart))))
                .toList());
      }
      RuntimeException failure = null;
      for (int i = 0; i < attempts.size(); i++) {
        try {
          finish(claim.deliveries().get(i), claim.token(), attempts.get(i));
        } catch (RuntimeException e) {
          // La ligne garde son bail et repartira ; les autres sont finalisées quand même.
          failure = e;
        }
      }
      if (failure != null) {
        throw failure;
      }
    }
    return claim.deliveries().size();
  }

  private List<Long> wanted(Delivery delivery) {
    if (expired(delivery)) {
      return List.of();
    }
    Long only = delivery.subscriptionId();
    return only != null
        ? List.of(only)
        : targets.targetsOf(delivery.userId()).stream().map(PushTarget::id).toList();
  }

  private boolean expired(Delivery delivery) {
    return !delivery.expiresAt().isAfter(clock.instant());
  }

  /** Un envoi : place, échéance, puis propriété de l'appareil relue juste avant. */
  private Outcome attempt(Delivery delivery, long subscriptionId, Instant lastStart)
      throws InterruptedException {
    places.acquire();
    try {
      Optional<PushTarget> found = targets.target(subscriptionId, delivery.userId());
      if (found.isEmpty()) {
        return new Gone();
      }
      Instant now = now();
      if (now.isAfter(lastStart)) {
        return new Late();
      }
      PushTarget target = found.get();
      PushResult result =
          gateway.send(
              target,
              delivery.payloadJson().getBytes(StandardCharsets.UTF_8),
              Duration.ofSeconds(
                  PushRetryPolicy.ttlSeconds(delivery.attempts(), now, delivery.expiresAt())),
              Urgency.NORMAL);
      return new Sent(result, now(), describe(result, target.endpoint()));
    } finally {
      places.release();
    }
  }

  private void finish(Delivery delivery, Instant token, List<Attempt> attempts) {
    boolean targeted = delivery.subscriptionId() != null;
    Fate fate = expired(delivery) && attempts.isEmpty() ? new Failed(EXPIRED_ROW) : new Done();
    List<Child> children = new ArrayList<>();
    List<Long> delivered = new ArrayList<>();
    List<Long> gone = new ArrayList<>();
    for (Attempt attempt : attempts) {
      Outcome outcome = await(attempt.outcome());
      if (outcome == null) {
        return;
      }
      long id = attempt.subscriptionId();
      if (outcome instanceof Late) {
        Instant now = now();
        if (targeted) {
          fate = new Again(delivery.attempts(), now, null);
        } else {
          children.add(new Child(id, ChildStatus.PENDING, delivery.attempts(), now, now, null));
        }
      } else if (outcome instanceof Sent sent) {
        if (sent.result() instanceof PushResult.Delivered) {
          delivered.add(id);
        } else if (sent.result() instanceof PushResult.Expired) {
          gone.add(id);
        }
        PushRetryPolicy.Decision decision =
            PushRetryPolicy.decide(
                sent.result(), delivery.attempts(), sent.at(), delivery.expiresAt());
        if (decision instanceof PushRetryPolicy.Retry retry) {
          int next = delivery.attempts() + 1;
          if (targeted) {
            fate = new Again(next, retry.availableAt(), sent.error());
          } else {
            children.add(
                new Child(
                    id, ChildStatus.PENDING, next, sent.at(), retry.availableAt(), sent.error()));
          }
        } else if (decision instanceof PushRetryPolicy.Abandoned) {
          if (targeted) {
            fate = new Failed(sent.error());
          } else {
            children.add(
                new Child(
                    id,
                    ChildStatus.FAILED,
                    delivery.attempts(),
                    sent.at(),
                    sent.at(),
                    sent.error()));
          }
        }
      }
    }
    transactions.settle(delivery, token, new Settlement(fate, children, delivered, gone));
  }

  /** Résultat d'un envoi ; nul si le processus s'arrête (la ligne repartira à la fin du bail). */
  private static @Nullable Outcome await(Future<Outcome> future) {
    try {
      return future.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (ExecutionException e) {
      if (e.getCause() instanceof Error error) {
        throw error;
      }
      throw new IllegalStateException("envoi interrompu", e);
    }
  }

  /** Code ou cause, puis l'hôte s'il est de la liste blanche ; jamais l'adresse. */
  private static String describe(PushResult result, String endpoint) {
    String code =
        switch (result) {
          case PushResult.Delivered delivered -> "";
          case PushResult.Expired gone -> Integer.toString(gone.status());
          case PushResult.Refused refused -> Integer.toString(refused.status());
          case PushResult.Failure failure -> failure.kind().name();
        };
    String host =
        EndpointAllowlist.isAllowed(endpoint)
            ? PhpParseUrl.parse(endpoint).map(PhpParseUrl.Parts::host).orElse(null)
            : null;
    String text = host == null ? code : code + " " + host;
    return text.length() > MAX_ERROR_LENGTH ? text.substring(0, MAX_ERROR_LENGTH) : text;
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }
}
