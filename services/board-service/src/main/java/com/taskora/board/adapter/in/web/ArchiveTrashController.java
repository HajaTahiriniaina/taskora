package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.ArchivedCardsRequest;
import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.GetBoardTrashQuery;
import com.taskora.board.application.port.in.ListArchivedCardsQuery;
import com.taskora.board.application.port.in.ListArchivedListsQuery;
import com.taskora.board.domain.model.ArchiveSearch;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Archives et corbeille d'un tableau (board-service.yaml, T2 : {@code listArchivedCards}, {@code
 * listArchivedLists}, {@code getBoardTrash}). Paramètres analysés après la politique d'accès.
 */
@RestController
@RequestMapping("/api/boards")
public class ArchiveTrashController {
  private final ListArchivedCardsQuery archivedCards;
  private final ListArchivedListsQuery archivedLists;
  private final GetBoardTrashQuery trash;

  public ArchiveTrashController(
      ListArchivedCardsQuery archivedCards,
      ListArchivedListsQuery archivedLists,
      GetBoardTrashQuery trash) {
    this.archivedCards = archivedCards;
    this.archivedLists = archivedLists;
    this.trash = trash;
  }

  @GetMapping("/{id}/archived")
  public Map<String, @Nullable Object> archived(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      HttpServletRequest request) {
    return ReadJsonViews.archived(
        archivedCards.listArchivedCards(
            me.id(),
            PathIdConverter.board(id),
            () -> {
              QueryParams params = RequestQuery.of(request);
              long offset = Math.max(0L, params.integer("offset", 0L));
              return new ArchivedCardsRequest(
                  offset, ArchiveSearch.of(params.single("q").orElse("")));
            }));
  }

  @GetMapping("/{id}/archived-lists")
  public List<Map<String, @Nullable Object>> archivedLists(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return archivedLists.listArchivedLists(me.id(), PathIdConverter.board(id)).stream()
        .map(ReadJsonViews::list)
        .toList();
  }

  @GetMapping("/{id}/trash")
  public Map<String, @Nullable Object> trash(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return ReadJsonViews.trash(trash.getBoardTrash(me.id(), PathIdConverter.board(id)));
  }
}
