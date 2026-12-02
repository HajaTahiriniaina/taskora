package com.taskora.board.application.service;

import com.taskora.board.application.port.in.BoardCardsRequest;
import com.taskora.board.application.port.in.CardPageRequest;
import com.taskora.board.application.port.in.CardPageView;
import com.taskora.board.application.port.in.CardView;
import com.taskora.board.application.port.in.ListBoardCardsQuery;
import com.taskora.board.application.port.in.ListCardsQuery;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.CardSearchPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Pages de cartes ouvertes (B-ADR-8, B-ADR-14 point 4) : la politique d'accès (une requête) précède
 * l'analyse des paramètres et toute lecture ; le nombre de requêtes est constant (identifiants,
 * totaux, hydratation par lots), jamais une requête par carte ni par liste.
 */
public class CardListingService implements ListCardsQuery, ListBoardCardsQuery {
  /** Nombre maximal de listes d'un chargement groupé. */
  static final int MAX_LISTS = 20;

  private final UnitOfWorkPort unitOfWork;
  private final BoardAccessQueryPort boardAccess;
  private final ChildAccessQueryPort childAccess;
  private final CardSearchPort search;
  private final CardReadModelPort reads;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble les lectures de pages.
   *
   * @param unitOfWork transaction de lecture (instantané cohérent)
   * @param boardAccess données d'accès aux tableaux
   * @param childAccess données d'accès aux listes
   * @param search recherche des identifiants de cartes
   * @param reads hydratation des cartes
   */
  public CardListingService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort childAccess,
      CardSearchPort search,
      CardReadModelPort reads) {
    this.unitOfWork = unitOfWork;
    this.boardAccess = boardAccess;
    this.childAccess = childAccess;
    this.search = search;
    this.reads = reads;
  }

  @Override
  public CardPageView listCards(UserId caller, ListId list, Supplier<CardPageRequest> request) {
    return unitOfWork.inTransaction(() -> {
      policy.requireMemberOfChild(childAccess.list(list, caller));
      CardPageRequest page = request.get();
      List<CardId> ids = search.pageIds(list, page.filter(), caller, page.offset(), page.limit());
      long total = search.totals(List.of(list), page.filter(), caller).getOrDefault(list, 0L);
      return view(reads.cards(ids), total, page.offset());
    });
  }

  @Override
  public Map<Integer, CardPageView> listBoardCards(
      UserId caller, BoardId board, Supplier<BoardCardsRequest> request) {
    return unitOfWork.inTransaction(() -> {
      policy.requireMember(boardAccess.load(board, caller));
      BoardCardsRequest wanted = request.get();
      List<ListId> lists = retained(wanted.lists(), search.openListIds(board));
      if (lists.isEmpty()) {
        return Map.of();
      }
      Map<ListId, Long> totals = search.totals(lists, wanted.filter(), caller);
      Map<ListId, List<CardId>> firstIds =
          search.firstPages(lists, wanted.filter(), caller, wanted.limit());
      List<CardId> allIds = new ArrayList<>();
      lists.forEach(l -> allIds.addAll(firstIds.getOrDefault(l, List.of())));
      Map<Integer, List<CardView>> byList = new LinkedHashMap<>();
      for (CardView card : reads.cards(allIds)) {
        byList.computeIfAbsent(card.listId(), k -> new ArrayList<>()).add(card);
      }
      Map<Integer, CardPageView> out = new LinkedHashMap<>();
      for (ListId l : lists) {
        out.put(
            l.value(),
            view(byList.getOrDefault(l.value(), List.of()), totals.getOrDefault(l, 0L), 0));
      }
      return out;
    });
  }

  /**
   * Listes demandées qui sont des listes ouvertes du tableau, dans l'ordre demandé, doublons
   * fusionnés, 20 au plus (IDOR : une liste d'un autre tableau n'est jamais retenue).
   */
  private static List<ListId> retained(List<Long> wanted, List<Integer> openLists) {
    Set<Integer> open = new HashSet<>(openLists);
    Set<Integer> picked = new LinkedHashSet<>();
    for (long id : wanted) {
      if (picked.size() >= MAX_LISTS) {
        break;
      }
      if (id > 0 && id <= Integer.MAX_VALUE && open.contains((int) id)) {
        picked.add((int) id);
      }
    }
    return picked.stream().map(ListId::new).toList();
  }

  private static CardPageView view(List<CardView> items, long total, long offset) {
    return new CardPageView(items, total, offset, offset + items.size() < total);
  }
}
