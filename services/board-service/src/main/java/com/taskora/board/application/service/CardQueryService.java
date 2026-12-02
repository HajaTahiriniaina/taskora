package com.taskora.board.application.service;

import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.GetCardQuery;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;

/**
 * Lectures de cartes (B-ADR-8) : la politique d'accès (une requête) précède toute lecture ; le
 * nombre de requêtes ne dépend pas du volume.
 */
public class CardQueryService implements GetCardQuery {
  private final UnitOfWorkPort unitOfWork;
  private final ChildAccessQueryPort access;
  private final CardReadModelPort reads;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble les lectures de cartes.
   *
   * @param unitOfWork transaction de lecture (instantané cohérent)
   * @param access données d'accès aux ressources enfants
   * @param reads modèle de lecture des cartes
   */
  public CardQueryService(
      UnitOfWorkPort unitOfWork, ChildAccessQueryPort access, CardReadModelPort reads) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.reads = reads;
  }

  @Override
  public CardDetailView getCard(UserId caller, CardId card) {
    return unitOfWork.inTransaction(() -> {
      policy.requireMemberOfChild(access.card(card, caller));
      return reads.detail(card).orElseThrow(ResourceNotFoundException::new);
    });
  }
}
