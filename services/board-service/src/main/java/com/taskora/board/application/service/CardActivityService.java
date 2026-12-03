package com.taskora.board.application.service;

import com.taskora.board.application.port.in.ActivityPageRequest;
import com.taskora.board.application.port.in.ActivityPageView;
import com.taskora.board.application.port.in.ActivityView;
import com.taskora.board.application.port.in.GetCardActivityQuery;
import com.taskora.board.application.port.out.ActivityReaderPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import java.util.List;
import java.util.function.Supplier;

/**
 * Historique d'une carte ({@code CardController::activity} de Symfony) : politique d'accès (une
 * requête), lecture des paramètres, curseur (une requête, toujours exécutée : même nombre de
 * requêtes avec ou sans {@code before}), page et acteurs (une requête). Le nombre de requêtes ne
 * dépend pas du nombre d'entrées (B-ADR-8).
 */
public class CardActivityService implements GetCardActivityQuery {
  private final UnitOfWorkPort unitOfWork;
  private final ChildAccessQueryPort access;
  private final ActivityReaderPort activities;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble la lecture.
   *
   * @param unitOfWork transaction de lecture (instantané cohérent)
   * @param access données d'accès aux ressources enfants
   * @param activities lecture de l'historique
   */
  public CardActivityService(
      UnitOfWorkPort unitOfWork, ChildAccessQueryPort access, ActivityReaderPort activities) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.activities = activities;
  }

  @Override
  public ActivityPageView page(
      UserId caller, CardId card, Supplier<ActivityPageRequest> requestSupplier) {
    return unitOfWork.inTransaction(() -> {
      policy.requireMemberOfChild(access.card(card, caller));
      ActivityPageRequest request = requestSupplier.get();
      int limit = request.effectiveLimit();
      List<ActivityView> items =
          activities.page(card, activities.cursor(request.before(), card), limit + 1);
      boolean hasMore = items.size() > limit;
      return new ActivityPageView(hasMore ? items.subList(0, limit) : items, hasMore);
    });
  }
}
