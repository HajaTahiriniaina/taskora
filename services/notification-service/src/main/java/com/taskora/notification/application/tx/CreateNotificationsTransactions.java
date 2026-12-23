package com.taskora.notification.application.tx;

import com.taskora.notification.application.port.in.CreateNotificationsUseCase;
import com.taskora.notification.application.port.out.DirectoryPort;
import com.taskora.notification.application.port.out.EventReceiptPort;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.NotificationCreationPort;
import com.taskora.notification.application.port.out.PushDeliveryEnqueuePort;
import com.taskora.notification.application.port.out.PushWakeUpPort;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.application.port.out.VapidConfigPort;
import com.taskora.notification.domain.model.NotificationRequestedRules;
import com.taskora.notification.domain.model.PushPayload;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Création interne en une transaction, réveil après validation (N-ADR-13 point 2) : reçu en
 * premier, puis parents et comptes, notifications et lignes de file, avec les règles de {@code
 * Notifier::notify} (jamais l'acteur, sans doublon, destinataire inconnu ignoré).
 */
public final class CreateNotificationsTransactions implements CreateNotificationsUseCase {
  private static final String RECEIPT_TYPE = "NotificationRequested";

  private final UnitOfWorkPort unitOfWork;
  private final EventReceiptPort receipts;
  private final DirectoryPort directory;
  private final NotificationCreationPort notifications;
  private final PushDeliveryEnqueuePort pushQueue;
  private final VapidConfigPort vapid;
  private final PushWakeUpPort wakeUp;
  private final LegacyClockPort clock;

  /**
   * Crée le cas d'utilisation.
   *
   * @param unitOfWork unité de travail de la base
   * @param receipts reçus partagés avec Symfony
   * @param directory lectures croisées
   * @param notifications insertion des notifications
   * @param pushQueue file des bannières
   * @param vapid configuration Web Push
   * @param wakeUp réveil du relais
   * @param clock heure murale de Paris
   */
  public CreateNotificationsTransactions(
      UnitOfWorkPort unitOfWork,
      EventReceiptPort receipts,
      DirectoryPort directory,
      NotificationCreationPort notifications,
      PushDeliveryEnqueuePort pushQueue,
      VapidConfigPort vapid,
      PushWakeUpPort wakeUp,
      LegacyClockPort clock) {
    this.unitOfWork = unitOfWork;
    this.receipts = receipts;
    this.directory = directory;
    this.notifications = notifications;
    this.pushQueue = pushQueue;
    this.vapid = vapid;
    this.wakeUp = wakeUp;
    this.clock = clock;
  }

  /** Résultat de la transaction : le réveil n'a lieu qu'une fois celle-ci validée. */
  private record Written(int created, boolean queued) {
    static final Written NOTHING = new Written(0, false);
  }

  @Override
  public int create(NotificationRequestedRules.Accepted request) {
    Written written = unitOfWork.inTransaction(() -> write(request));
    if (written.queued()) {
      wakeUp.wakeUp();
    }
    return written.created();
  }

  private Written write(NotificationRequestedRules.Accepted request) {
    LocalDateTime now = clock.nowWall();
    if (!receipts.record(request.eventId(), RECEIPT_TYPE, now)) {
      return Written.NOTHING;
    }
    Long boardId = request.boardId();
    Long cardId = request.cardId();
    String boardTitle = null;
    if (boardId != null) {
      Optional<String> title = directory.boardTitle(boardId);
      if (title.isEmpty()) {
        return Written.NOTHING;
      }
      boardTitle = title.get();
    }
    if (cardId != null && !directory.cardExists(cardId)) {
      return Written.NOTHING;
    }

    Set<Long> wanted = new LinkedHashSet<>(request.recipientIds());
    Long actorId = request.actorId();
    Set<Long> looked = new LinkedHashSet<>(wanted);
    if (actorId != null) {
      looked.add(actorId);
    }
    Set<Long> users = directory.existingUsers(looked);
    Long actor = actorId != null && users.contains(actorId) ? actorId : null;
    List<Long> recipients = new ArrayList<>(wanted.size());
    for (Long id : wanted) {
      if (users.contains(id) && !id.equals(actor)) {
        recipients.add(id);
      }
    }
    if (recipients.isEmpty()) {
      return Written.NOTHING;
    }

    notifications.insertAll(
        request.type(), request.message(), actor, recipients, boardId, cardId, now);
    if (!vapid.configured()) {
      return new Written(recipients.size(), false);
    }
    pushQueue.enqueue(recipients, payload(request, boardTitle));
    return new Written(recipients.size(), true);
  }

  /** Un identifiant présent ici existe en base, il tient donc dans un INT. */
  private static String payload(
      NotificationRequestedRules.Accepted request, @Nullable String boardTitle) {
    Long boardId = request.boardId();
    Long cardId = request.cardId();
    return PushPayload.of(
            request.type(),
            request.message(),
            boardId == null ? null : Math.toIntExact(boardId),
            boardTitle,
            cardId == null ? null : Math.toIntExact(cardId))
        .json();
  }
}
