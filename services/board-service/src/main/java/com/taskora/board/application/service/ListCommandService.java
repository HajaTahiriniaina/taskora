package com.taskora.board.application.service;

import com.taskora.board.application.port.in.ListCommandsUseCase;
import com.taskora.board.application.port.in.ListView;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.ListCommandPort;
import com.taskora.board.application.port.out.ListCommandPort.LockedList;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.ListReorder;
import com.taskora.board.domain.model.PhpString;
import com.taskora.board.domain.model.PhpValues;
import com.taskora.board.domain.model.RequiredText;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.ChildAccessView;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Écritures sur les listes (B-ADR-3, B-ADR-4, B-ADR-14 point 1).
 *
 * <p>Chaque cas d'utilisation contrôle d'abord l'accès, <b>hors transaction</b>, puis analyse le
 * corps, puis ouvre une transaction dont les premières instructions sont les verrous ({@code
 * board}, puis {@code board_list} par identifiants croissants). Tout ce que la transaction lit
 * ensuite pour décider l'est par lecture verrouillante (état courant) : une lecture cohérente
 * ouvrirait un instantané qui peut ignorer la validation de la transaction qui vient de libérer le
 * verrou, et les {@code UPDATE} suivants seraient refusés (1020). L'état de la liste (corbeille,
 * archives) est donc relu sous verrou ; une collision (1213, 1205, 1020) est rejouée par {@code
 * JdbcUnitOfWork}.
 */
public class ListCommandService implements ListCommandsUseCase {
  private static final String TITLE = "title";
  private static final String COLOR = "color";
  private static final String IDS = "ids";
  private static final int TITLE_MAX = 160;
  private static final int COLOR_MAX = 20;

  private final UnitOfWorkPort unitOfWork;
  private final BoardAccessQueryPort boardAccess;
  private final ChildAccessQueryPort childAccess;
  private final ListCommandPort lists;
  private final RequestBodyParser parser;
  private final Clock clock;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble les cas d'utilisation.
   *
   * @param unitOfWork transactions (avec reprise sur conflit de verrou)
   * @param boardAccess données d'accès à un tableau
   * @param childAccess données d'accès à une liste
   * @param lists écritures sur les listes
   * @param parser analyse du corps
   * @param clock horloge
   */
  public ListCommandService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort childAccess,
      ListCommandPort lists,
      RequestBodyParser parser,
      Clock clock) {
    this.unitOfWork = unitOfWork;
    this.boardAccess = boardAccess;
    this.childAccess = childAccess;
    this.lists = lists;
    this.parser = parser;
    this.clock = clock;
  }

  @Override
  public ListView create(UserId caller, BoardId board, byte[] rawBody) {
    policy.requireMember(boardAccess.load(board, caller));
    ParsedBody body = parser.parse(rawBody);
    String title = RequiredText.of(TITLE, body.string(TITLE).orElse(""), TITLE_MAX);
    return unitOfWork.inTransaction(() -> {
      lists.lockBoard(board);
      // Toutes les listes comptent, archivées et dans la corbeille comprises (FA8).
      int last = lists.lockAll(board).stream().mapToInt(LockedList::position).max().orElse(-1);
      ListId id = lists.insert(board, title, last + 1);
      return new ListView(id.value(), title, last + 1, null, null, 0);
    });
  }

  @Override
  public void reorder(UserId caller, BoardId board, byte[] rawBody) {
    policy.requireMember(boardAccess.load(board, caller));
    ParsedBody body = parser.parse(rawBody);
    List<Integer> ids = reorderIds(body);
    if (ids.isEmpty()) {
      return;
    }
    unitOfWork.inTransaction(() -> {
      lists.lockBoard(board);
      List<ListReorder.OpenList> open =
          lists.lockAll(board).stream()
              .filter(LockedList::open)
              .map(list -> new ListReorder.OpenList(list.id().value(), list.position()))
              .toList();
      for (ListReorder.Change change : ListReorder.compute(open, ids)) {
        lists.setPosition(new ListId(change.listId()), change.newPosition());
      }
      return Boolean.TRUE;
    });
  }

  /** {@code ids} absent ou {@code null} : vide ; non tableau : 400 (E22) ; sinon {@code intval}. */
  private static List<Integer> reorderIds(ParsedBody body) {
    Object raw = body.raw(IDS);
    if (raw == null) {
      return List.of();
    }
    if (!(raw instanceof List<?>) && !(raw instanceof Map<?, ?>)) {
      throw new ValidationException(DomainMessages.notArray(IDS));
    }
    List<Integer> ids = new ArrayList<>();
    for (Object element : PhpValues.toArray(raw)) {
      long value = PhpValues.toInt(element);
      // Aucune liste n'a l'identifiant 0 : une valeur hors de l'intervalle des identifiants
      // consomme son indice sans correspondre à rien.
      ids.add(value >= 1 && value <= Integer.MAX_VALUE ? (int) value : 0);
    }
    return ids;
  }

  @Override
  public ListView update(UserId caller, ListId list, byte[] rawBody) {
    requireList(caller, list);
    ParsedBody body = parser.parse(rawBody);
    String title =
        body.has(TITLE) ? RequiredText.of(TITLE, body.string(TITLE).orElse(""), TITLE_MAX) : null;
    boolean colorChanged = body.has(COLOR);
    String color = colorChanged ? color(body) : null;
    return unitOfWork.inTransaction(() -> {
      requireOpenOrArchived(lockList(list));
      if (title != null || colorChanged) {
        lists.update(list, title, colorChanged, color);
      }
      return view(list);
    });
  }

  /** Couleur : {@code null} ou chaîne (E22) ; « falsy » de PHP → {@code null} ; 20 au plus. */
  private static @Nullable String color(ParsedBody body) {
    Object raw = body.raw(COLOR);
    if (raw == null) {
      return null;
    }
    if (!(raw instanceof String text)) {
      throw new ValidationException(DomainMessages.notString(COLOR));
    }
    if (PhpValues.isFalsy(text)) {
      return null;
    }
    if (PhpString.length(text) > COLOR_MAX) {
      throw new ValidationException(DomainMessages.INVALID_COLOR);
    }
    return text;
  }

  @Override
  public void trash(UserId caller, ListId list) {
    requireList(caller, list);
    unitOfWork.inTransaction(() -> {
      requireOpenOrArchived(lockList(list));
      lists.markTrashed(list, caller, clock.instant());
      return Boolean.TRUE;
    });
  }

  @Override
  public ListView archive(UserId caller, ListId list) {
    requireList(caller, list);
    return unitOfWork.inTransaction(() -> {
      if (!requireOpenOrArchived(lockList(list)).archived()) {
        lists.markArchived(list, clock.instant());
      }
      return view(list);
    });
  }

  @Override
  public ListView restoreArchived(UserId caller, ListId list) {
    BoardId board = boardOf(requireList(caller, list));
    return unitOfWork.inTransaction(() -> {
      lists.lockBoard(board);
      List<LockedList> all = lists.lockAll(board);
      if (requireOpenOrArchived(find(all, list)).archived()) {
        lists.restoreArchived(list, lastOpenPosition(all) + 1);
      }
      return view(list);
    });
  }

  @Override
  public ListView restoreTrashed(UserId caller, ListId list) {
    ChildAccessView access = childAccess.list(list, caller);
    policy.requireTrashedChild(access);
    BoardId board = boardOf(access);
    return unitOfWork.inTransaction(() -> {
      lists.lockBoard(board);
      List<LockedList> all = lists.lockAll(board);
      LockedList locked = find(all, list);
      if (!locked.trashed()) {
        throw new ResourceNotFoundException(DomainMessages.ELEMENT_NOT_IN_TRASH);
      }
      // Une liste archivée puis supprimée retourne aux archives, sa position inchangée.
      Integer position = locked.archived() ? null : lastOpenPosition(all) + 1;
      lists.restoreTrashed(list, position);
      return view(list);
    });
  }

  /** Position la plus à droite des listes ouvertes ({@code -1} sans liste). */
  private static int lastOpenPosition(List<LockedList> all) {
    return all.stream().filter(LockedList::open).mapToInt(LockedList::position).max().orElse(-1);
  }

  private ChildAccessView requireList(UserId caller, ListId list) {
    ChildAccessView view = childAccess.list(list, caller);
    policy.requireMemberOfChild(view);
    return view;
  }

  /** Liste relue sous verrou : dans la corbeille depuis le contrôle d'accès → 404. */
  private static LockedList requireOpenOrArchived(LockedList list) {
    if (list.trashed()) {
      throw new ResourceNotFoundException(DomainMessages.ELEMENT_IN_TRASH);
    }
    return list;
  }

  private static BoardId boardOf(ChildAccessView view) {
    BoardId board = view.boardId();
    if (board == null) {
      throw new ResourceNotFoundException();
    }
    return board;
  }

  private LockedList lockList(ListId list) {
    return find(lists.lock(List.of(list)), list);
  }

  private static LockedList find(List<LockedList> locked, ListId list) {
    return locked.stream()
        .filter(candidate -> candidate.id().equals(list))
        .findFirst()
        .orElseThrow(ResourceNotFoundException::new);
  }

  private ListView view(ListId list) {
    return lists.view(list).orElseThrow(ResourceNotFoundException::new);
  }
}
