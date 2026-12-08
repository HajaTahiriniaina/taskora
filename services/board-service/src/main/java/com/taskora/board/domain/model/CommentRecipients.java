package com.taskora.board.domain.model;

import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Destinataires de la notification {@code card_comment} (B-ADR-16 point 6) : assignés (id
 * croissant), créateur (si non nul), mentionnés (id croissant) ; auteur retiré ; doublons retirés
 * (première occurrence) ; lots de 500 au plus.
 */
public final class CommentRecipients {
  /** Destinataires d'un message au plus ({@code NotificationRequested.recipientIds}). */
  public static final int MAX_PER_MESSAGE = 500;

  private CommentRecipients() {}

  /**
   * Liste ordonnée des destinataires.
   *
   * @param assignees assignés de la carte
   * @param creator créateur de la carte, ou {@code null}
   * @param mentioned membres mentionnés
   * @param author auteur du commentaire
   * @return destinataires (vide : aucun message)
   */
  public static List<UserId> of(
      List<UserId> assignees, @Nullable UserId creator, List<UserId> mentioned, UserId author) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Découpage en messages de {@value #MAX_PER_MESSAGE} destinataires au plus, dans l'ordre.
   *
   * @param recipients destinataires
   * @return lots
   */
  public static List<List<UserId>> batches(List<UserId> recipients) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
