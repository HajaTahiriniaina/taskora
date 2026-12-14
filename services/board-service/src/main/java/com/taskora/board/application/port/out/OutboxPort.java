package com.taskora.board.application.port.out;

import com.taskora.board.domain.event.DomainEvent;
import com.taskora.board.domain.event.NotificationRequested;
import com.taskora.board.domain.event.StorageKeysReleased;
import com.taskora.board.domain.model.BoardId;
import java.time.Instant;
import java.util.List;

/** Outbox transactionnelle {@code board.outbox_message} (B-ADR-5). */
public interface OutboxPort {

  /**
   * Écrit un événement de domaine ({@code broker}, {@code HELD}) dans la transaction courante.
   *
   * @param event événement
   */
  void append(DomainEvent event);

  /**
   * Écrit une notification ({@code symfony-notifications}, {@code PENDING}) dans la transaction
   * courante.
   *
   * @param notification notification composée, rattachée à un tableau
   * @throws IllegalArgumentException si la notification ne cite aucun tableau (utiliser {@link
   *     #append(NotificationRequested, BoardId)})
   */
  void append(NotificationRequested notification);

  /**
   * Écrit une notification rattachée à son tableau ({@code aggregate_id}) quand la charge n'en cite
   * pas ({@code member_removed}, FA13).
   *
   * @param notification notification composée
   * @param aggregate tableau concerné
   */
  void append(NotificationRequested notification, BoardId aggregate);

  /**
   * Écrit les clés de stockage à libérer ({@code symfony-storage}, {@code PENDING}) dans la
   * transaction courante ; le relais planifié les livre ensuite (T5).
   *
   * @param released clés d'un message (1 à 5 000), rattachées à leur tableau
   */
  void append(StorageKeysReleased released);

  /**
   * Verrouille un lot de messages dus ({@code FOR UPDATE SKIP LOCKED}), des destinations {@code
   * symfony-notifications} et {@code symfony-storage}, et pose le bail (jeton rendu dans {@link
   * PendingMessage#lease()}).
   *
   * @param now instant courant (UTC)
   * @param limit taille du lot
   * @return messages
   */
  List<PendingMessage> lockDue(Instant now, int limit);

  /**
   * Message livré. Sans effet (abandon silencieux) si le relais ne détient plus le bail.
   *
   * @param message message réservé
   * @param at instant
   * @return vrai si la ligne a été modifiée, faux si le bail était perdu
   */
  boolean markDelivered(PendingMessage message, Instant at);

  /**
   * Échec définitif. Sans effet si le relais ne détient plus le bail.
   *
   * @param message message réservé
   * @param error cause sans donnée personnelle
   * @return vrai si la ligne a été modifiée, faux si le bail était perdu
   */
  boolean markFailed(PendingMessage message, String error);

  /**
   * Échec rejouable : nouvelle échéance. Sans effet si le relais ne détient plus le bail.
   *
   * @param message message réservé
   * @param next prochaine tentative
   * @param error cause sans donnée personnelle
   * @return vrai si la ligne a été modifiée, faux si le bail était perdu
   */
  boolean reschedule(PendingMessage message, Instant next, String error);

  /**
   * Purge des messages livrés avant un instant.
   *
   * @param before limite
   * @return nombre de messages supprimés
   */
  int purgeDeliveredBefore(Instant before);
}
