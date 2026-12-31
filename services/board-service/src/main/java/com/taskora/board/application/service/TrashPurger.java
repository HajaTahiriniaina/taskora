package com.taskora.board.application.service;

import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.FileUsagePort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.TrashPurgeCommandPort;
import com.taskora.board.application.port.out.TrashPurgeCommandPort.LockedItem;
import com.taskora.board.application.port.out.TrashPurgeCommandPort.Removed;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.event.BoardPurged;
import com.taskora.board.domain.event.CardPurged;
import com.taskora.board.domain.event.DomainEvent;
import com.taskora.board.domain.event.ListPurged;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.exception.BoardInTrashException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import com.taskora.board.domain.model.UserId;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Cœur partagé par les routes et le planificateur (B-ADR-17 point 3) : une transaction par élément,
 * Java pur (aucune dépendance Spring).
 *
 * <p>Dans la transaction : verrous et relecture de {@code deleted_at}, lecture des clés des pièces
 * jointes et des textes, suppression, recherche des fichiers qui servent encore ailleurs
 * (SC-TRASH-020), puis messages {@code StorageKeysReleased} et événement {@code HELD}. Rien ne part
 * vers le réseau : la libération des fichiers passe par l'outbox, après validation.
 */
public class TrashPurger {
  private final TrashPurgeCommandPort commands;
  private final FileRelease release;
  private final OutboxPort outbox;
  private final UnitOfWorkPort unitOfWork;
  private final Clock clock;

  /**
   * Résultat d'une purge.
   *
   * @param lists listes emportées
   * @param cards cartes emportées
   * @param keys clés publiées
   * @param messages messages {@code StorageKeysReleased} écrits
   */
  public record Purged(int lists, int cards, int keys, int messages) {}

  /**
   * Assemble le cœur.
   *
   * @param commands ordres JDBC
   * @param usages usages des fichiers dans toute la base
   * @param html analyse HTML5 des textes riches
   * @param outbox outbox transactionnelle
   * @param unitOfWork transaction
   * @param clock horloge
   */
  public TrashPurger(
      TrashPurgeCommandPort commands,
      FileUsagePort usages,
      CommentHtmlPort html,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      Clock clock) {
    this.commands = commands;
    this.release = new FileRelease(usages, html, outbox);
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  /**
   * Purge un élément dans une transaction.
   *
   * @param target nature
   * @param id identifiant
   * @param mode façon de purger
   * @param trigger déclencheur
   * @param actor auteur ({@code null} pour la purge planifiée)
   * @param bound seuil de la purge planifiée
   * @return résultat, ou vide si l'élément a disparu ou n'est plus purgeable
   */
  public Optional<Purged> purge(
      PurgeTarget target,
      int id,
      PurgeMode mode,
      PurgeTrigger trigger,
      @Nullable UserId actor,
      LocalDateTime bound) {
    return unitOfWork.inTransaction(
        () -> purgeInTransaction(target, id, mode, trigger, actor, bound));
  }

  private Optional<Purged> purgeInTransaction(
      PurgeTarget target,
      int id,
      PurgeMode mode,
      PurgeTrigger trigger,
      @Nullable UserId actor,
      LocalDateTime bound) {
    Optional<LockedItem> locked = commands.lock(target, id, mode, bound);
    if (locked.isEmpty()) {
      return Optional.empty();
    }
    LockedItem item = locked.get();
    if (mode == PurgeMode.USER && item.boardInTrash() && target != PurgeTarget.BOARD) {
      // Tableau mis dans la corbeille entre le contrôle d'accès et le verrou.
      throw new BoardInTrashException();
    }
    Map<String, String> candidates =
        release.candidates(commands.readKeys(item), commands.readTexts(item));
    Removed removed = commands.delete(item);
    Instant now = clock.instant();
    BoardId board = new BoardId(item.boardId());
    FileRelease.Released released = release.release(board, candidates, now);
    outbox.append(event(target, id, board, actor, trigger, removed, now));
    return Optional.of(
        new Purged(removed.lists(), removed.cards(), released.keys(), released.messages()));
  }

  private static DomainEvent event(
      PurgeTarget target,
      int id,
      BoardId board,
      @Nullable UserId actor,
      PurgeTrigger trigger,
      Removed removed,
      Instant now) {
    UUID eventId = UUID.randomUUID();
    return switch (target) {
      case CARD -> new CardPurged(eventId, now, board, actor, new CardId(id), trigger);
      case LIST ->
          new ListPurged(eventId, now, board, actor, new ListId(id), removed.cards(), trigger);
      case BOARD ->
          new BoardPurged(eventId, now, board, actor, removed.lists(), removed.cards(), trigger);
    };
  }
}
