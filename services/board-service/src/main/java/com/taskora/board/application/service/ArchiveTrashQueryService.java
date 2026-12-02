package com.taskora.board.application.service;

import com.taskora.board.application.port.in.ArchivedCardPageView;
import com.taskora.board.application.port.in.ArchivedCardView;
import com.taskora.board.application.port.in.ArchivedCardsRequest;
import com.taskora.board.application.port.in.BoardTrashView;
import com.taskora.board.application.port.in.CardView;
import com.taskora.board.application.port.in.GetBoardTrashQuery;
import com.taskora.board.application.port.in.ListArchivedCardsQuery;
import com.taskora.board.application.port.in.ListArchivedListsQuery;
import com.taskora.board.application.port.in.ListView;
import com.taskora.board.application.port.out.ArchiveTrashReadPort;
import com.taskora.board.application.port.out.ArchiveTrashReadPort.ArchivedPage;
import com.taskora.board.application.port.out.ArchiveTrashReadPort.ArchivedRef;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Archives et corbeille d'un tableau (B-ADR-8) : accès au tableau (une requête) avant les
 * paramètres et toute lecture ; nombre de requêtes constant.
 */
public class ArchiveTrashQueryService
    implements ListArchivedCardsQuery, ListArchivedListsQuery, GetBoardTrashQuery {
  private final UnitOfWorkPort unitOfWork;
  private final BoardAccessQueryPort access;
  private final ArchiveTrashReadPort archives;
  private final CardReadModelPort reads;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble les lectures.
   *
   * @param unitOfWork transaction de lecture (instantané cohérent)
   * @param access données d'accès aux tableaux
   * @param archives lectures des archives et de la corbeille
   * @param reads hydratation des cartes
   */
  public ArchiveTrashQueryService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort access,
      ArchiveTrashReadPort archives,
      CardReadModelPort reads) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.archives = archives;
    this.reads = reads;
  }

  @Override
  public ArchivedCardPageView listArchivedCards(
      UserId caller, BoardId board, Supplier<ArchivedCardsRequest> request) {
    return unitOfWork.inTransaction(() -> {
      policy.requireMember(access.load(board, caller));
      ArchivedCardsRequest page = request.get();
      ArchivedPage found = archives.archivedCards(board, page.search(), page.offset(), PAGE_SIZE);
      List<CardId> ids = found.refs().stream().map(ArchivedRef::card).toList();
      Map<Integer, String> titles = new HashMap<>();
      found.refs().forEach(r -> titles.put(r.card().value(), r.listTitle()));
      List<ArchivedCardView> items = new ArrayList<>(ids.size());
      for (CardView card : reads.cards(ids)) {
        items.add(new ArchivedCardView(card, titles.getOrDefault(card.id(), "")));
      }
      return new ArchivedCardPageView(
          items, found.total(), page.offset() + items.size() < found.total());
    });
  }

  @Override
  public List<ListView> listArchivedLists(UserId caller, BoardId board) {
    return unitOfWork.inTransaction(() -> {
      policy.requireMember(access.load(board, caller));
      return archives.archivedLists(board);
    });
  }

  @Override
  public BoardTrashView getBoardTrash(UserId caller, BoardId board) {
    return unitOfWork.inTransaction(() -> {
      policy.requireMember(access.load(board, caller));
      return archives.trash(board, BoardTrashView.MAX_CARDS);
    });
  }
}
