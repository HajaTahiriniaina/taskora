package com.taskora.board.application.service;

import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.TrashPurgeCommandPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import com.taskora.board.domain.model.UserId;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Cœur partagé par les routes et le planificateur (B-ADR-17 point 3) : une transaction par élément,
 * Java pur (aucune dépendance Spring).
 */
public class TrashPurger {
  private final TrashPurgeCommandPort commands;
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
   * @param outbox outbox transactionnelle
   * @param unitOfWork transaction
   * @param clock horloge
   */
  public TrashPurger(
      TrashPurgeCommandPort commands, OutboxPort outbox, UnitOfWorkPort unitOfWork, Clock clock) {
    this.commands = commands;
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
    throw new UnsupportedOperationException("BackCodeur");
  }
}
