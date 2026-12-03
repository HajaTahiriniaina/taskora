package com.taskora.board.application.service;

import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.CardPlacementUseCase;
import com.taskora.board.application.port.in.CardView;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.CardCommandPort;
import com.taskora.board.application.port.out.CardCommandPort.LockedCard;
import com.taskora.board.application.port.out.CardCommandPort.NewCard;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.ListCommandPort;
import com.taskora.board.application.port.out.ListCommandPort.LockedList;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UserDirectoryPort;
import com.taskora.board.domain.event.NotificationRequested;
import com.taskora.board.domain.event.NotificationTexts;
import com.taskora.board.domain.event.NotificationType;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.PhpString;
import com.taskora.board.domain.model.PhpValues;
import com.taskora.board.domain.model.PositionShift;
import com.taskora.board.domain.model.RequiredText;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.model.UserSummary;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.ChildAccessView;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Créations, déplacements, archivages et mises à la corbeille de cartes (B-ADR-3, B-ADR-4, B-ADR-14
 * point 1).
 *
 * <p>Ordre des verrous : {@code board} (numéro, création seulement) → {@code board_list}
 * (identifiants croissants) → {@code card}. L'accès est contrôlé <b>hors transaction</b> ; la
 * transaction s'ouvre sur les instructions de verrou et l'état de la carte et des listes
 * (corbeille, archives) est relu sous verrou. Tout ce qu'elle lit pour décider l'est par lecture
 * verrouillante (état courant) : une lecture cohérente ouvrirait un instantané qui peut ignorer la
 * validation de la transaction qui vient de libérer le verrou, et les {@code UPDATE} suivants
 * seraient refusés (1020). Quand la carte a changé de liste entre la lecture initiale et le verrou,
 * le travail est repris avec la bonne liste ; un conflit de verrou est rejoué par {@code
 * JdbcUnitOfWork}.
 */
public class CardPlacementService implements CardPlacementUseCase {
  private static final String TITLE = "title";
  private static final int TITLE_MAX = 255;
  private static final int MESSAGE_MAX = 500;
  private static final int PLACEMENT_ATTEMPTS = 5;

  private final UnitOfWorkPort unitOfWork;
  private final ChildAccessQueryPort access;
  private final ListCommandPort lists;
  private final CardCommandPort cards;
  private final CardReadModelPort reads;
  private final ActivityWriterPort activity;
  private final OutboxPort outbox;
  private final UserDirectoryPort users;
  private final RequestBodyParser parser;
  private final Clock clock;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble les cas d'utilisation.
   *
   * @param unitOfWork transactions (avec reprise sur conflit de verrou)
   * @param access données d'accès aux listes et aux cartes
   * @param lists verrous des listes
   * @param cards écritures sur les cartes
   * @param reads modèle de lecture des cartes
   * @param activity historique
   * @param outbox outbox transactionnelle
   * @param users comptes
   * @param parser analyse du corps
   * @param clock horloge
   */
  public CardPlacementService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      ListCommandPort lists,
      CardCommandPort cards,
      CardReadModelPort reads,
      ActivityWriterPort activity,
      OutboxPort outbox,
      UserDirectoryPort users,
      RequestBodyParser parser,
      Clock clock) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.lists = lists;
    this.cards = cards;
    this.reads = reads;
    this.activity = activity;
    this.outbox = outbox;
    this.users = users;
    this.parser = parser;
    this.clock = clock;
  }

  // ------------------------------------------------------------------ création

  @Override
  public CardView create(UserId caller, ListId list, byte[] rawBody) {
    BoardId board = boardOf(requireList(caller, list));
    ParsedBody body = parser.parse(rawBody);
    String title = RequiredText.of(TITLE, body.string(TITLE).orElse(""), TITLE_MAX);
    return unitOfWork.inTransaction(() -> {
      // Le numéro d'abord (verrou de la ligne board, première instruction), puis la liste, puis la
      // lecture de MAX(number) en dernier (ordre global de B-ADR-4, B-ADR-14 point 16).
      int reserved = cards.reserveNumber(board);
      LockedList locked = lockList(list);
      requireNotInTrash(locked);
      int position = PositionShift.appendPosition(cards.openCount(list));
      int number = cards.settleNumber(board, reserved);
      Instant now = clock.instant();
      CardId id = cards.insert(new NewCard(title, position, now, list, caller, number, board));
      Map<String, @Nullable Object> data = new LinkedHashMap<>();
      data.put("list", locked.title());
      activity.write(id, caller, "created", data);
      return reads.cards(List.of(id)).stream()
          .findFirst()
          .orElseThrow(ResourceNotFoundException::new);
    });
  }

  // ------------------------------------------------------------------ déplacement

  @Override
  public Moved move(UserId caller, CardId card, byte[] rawBody) {
    ChildAccessView view = access.card(card, caller);
    policy.requireMemberOfChild(view);
    if (view.archived()) {
      throw new ValidationException(DomainMessages.RESTORE_CARD_FIRST);
    }
    BoardId board = boardOf(view);
    ParsedBody body = parser.parse(rawBody);
    ListId target = requireTarget(caller, board, PhpValues.toInt(body.raw("listId")));
    int requested = saturate(PhpValues.toInt(body.raw("position")));
    return placed(card, source -> moveLocked(caller, card, source, target, requested));
  }

  /** Déplacement sous verrous ; vide si la carte a changé de liste depuis la lecture initiale. */
  private Optional<Moved> moveLocked(
      UserId caller, CardId card, ListId source, ListId target, int requested) {
    List<LockedList> locked = lockLists(source, target);
    LockedCard current = lockCard(card);
    if (!current.list().equals(source)) {
      return Optional.empty();
    }
    LockedList from = find(locked, source);
    LockedList to = find(locked, target);
    requireMovable(current, from, to);
    boolean sameList = source.equals(target);
    PositionShift.Move move =
        sameList
            ? PositionShift.withinList(cards.openCount(source), current.position(), requested)
            : PositionShift.toOtherList(current.position(), cards.openCount(target), requested);
    move.inSourceList().ifPresent(shift -> cards.shift(source, shift, card));
    move.inTargetList().ifPresent(shift -> cards.shift(target, shift, card));
    if (!sameList) {
      cards.place(card, target, move.finalPosition());
      moved(caller, current, from, to);
    } else if (move.finalPosition() != current.position()) {
      cards.setPosition(card, move.finalPosition());
    }
    return Optional.of(new Moved(card.value(), target.value(), move.finalPosition()));
  }

  /**
   * Contrôles refaits sous verrou (SC-LIST-013) : la liste cible a pu être archivée ou mise dans la
   * corbeille entre-temps.
   */
  private static void requireMovable(LockedCard card, LockedList from, LockedList to) {
    if (card.trashed() || to.trashed() || from.trashed()) {
      throw new ResourceNotFoundException(DomainMessages.ELEMENT_IN_TRASH);
    }
    if (card.archived()) {
      throw new ValidationException(DomainMessages.RESTORE_CARD_FIRST);
    }
    if (!to.board().equals(card.board())) {
      throw new ResourceNotFoundException();
    }
    if (to.archived()) {
      throw new ValidationException(DomainMessages.MOVE_TO_ARCHIVED_LIST);
    }
  }

  /**
   * Liste d'arrivée (E27) : autre tableau ou inexistante → 404 ; corbeille → 404 ; archivée → 400.
   */
  private ListId requireTarget(UserId caller, BoardId board, long wanted) {
    if (wanted < 1 || wanted > Integer.MAX_VALUE) {
      throw new ResourceNotFoundException();
    }
    ListId target = new ListId((int) wanted);
    ChildAccessView view = access.list(target, caller);
    if (!view.exists() || !board.equals(boardOf(view))) {
      throw new ResourceNotFoundException();
    }
    policy.requireMemberOfChild(view);
    if (view.archived()) {
      throw new ValidationException(DomainMessages.MOVE_TO_ARCHIVED_LIST);
    }
    return target;
  }

  /** Historique {@code moved} et notification {@code card_moved} (jamais l'acteur). */
  private void moved(UserId caller, LockedCard card, LockedList from, LockedList to) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put("from", from.title());
    data.put("to", to.title());
    activity.write(card.id(), caller, "moved", data);
    List<UserId> recipients =
        cards.assignees(card.id()).stream().filter(id -> !id.equals(caller)).distinct().toList();
    if (recipients.isEmpty()) {
      return;
    }
    String actorName = users.findById(caller).map(UserSummary::name).orElse("");
    String message =
        PhpString.truncate(
            NotificationTexts.cardMoved(actorName, card.title(), to.title()), MESSAGE_MAX);
    outbox.append(
        new NotificationRequested(
            UUID.randomUUID(),
            NotificationType.CARD_MOVED,
            caller,
            recipients,
            message,
            card.board(),
            card.id()));
  }

  /** Position demandée : {@code (int)} de PHP sur 64 bits, ramenée à un {@code int} sans signe. */
  private static int saturate(long value) {
    return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, value));
  }

  // ------------------------------------------------------------------ corbeille, archives

  @Override
  public void trash(UserId caller, CardId card) {
    policy.requireMemberOfChild(access.card(card, caller));
    placed(
        card,
        source -> {
          LockedList list = lockList(source);
          LockedCard current = lockCard(card);
          if (!current.list().equals(source)) {
            return Optional.empty();
          }
          requireNotInTrash(list, current);
          cards.trash(card, caller, clock.instant());
          if (!current.archived()) {
            cards.shift(source, PositionShift.closeGap(current.position()), card);
          }
          return Optional.of(Boolean.TRUE);
        });
  }

  @Override
  public CardDetailView archive(UserId caller, CardId card) {
    policy.requireMemberOfChild(access.card(card, caller));
    return placed(
        card,
        source -> {
          LockedList list = lockList(source);
          LockedCard current = lockCard(card);
          if (!current.list().equals(source)) {
            return Optional.empty();
          }
          requireNotInTrash(list, current);
          if (!current.archived()) {
            cards.archive(card, clock.instant());
            cards.shift(list.id(), PositionShift.closeGap(current.position()), card);
            activity.write(card, caller, "archived", Map.of());
          }
          return Optional.of(detail(card));
        });
  }

  @Override
  public CardDetailView restoreArchived(UserId caller, CardId card) {
    policy.requireMemberOfChild(access.card(card, caller));
    return placed(
        card,
        source -> {
          LockedList list = lockList(source);
          LockedCard current = lockCard(card);
          if (!current.list().equals(source)) {
            return Optional.empty();
          }
          requireNotInTrash(list, current);
          if (list.archived()) {
            throw new ValidationException(DomainMessages.listArchived(list.title()));
          }
          if (current.archived()) {
            cards.unarchive(card, PositionShift.appendPosition(cards.openCount(source)));
            activity.write(card, caller, "unarchived", listData(list));
          }
          return Optional.of(detail(card));
        });
  }

  @Override
  public CardDetailView restoreTrashed(UserId caller, CardId card) {
    policy.requireTrashedChild(access.card(card, caller));
    return placed(
        card,
        source -> {
          LockedList list = lockList(source);
          LockedCard current = lockCard(card);
          if (!current.list().equals(source)) {
            return Optional.empty();
          }
          if (!current.trashed()) {
            throw new ResourceNotFoundException(DomainMessages.ELEMENT_NOT_IN_TRASH);
          }
          if (list.trashed()) {
            throw new ValidationException(DomainMessages.listInTrash(list.title()));
          }
          // Une carte archivée puis supprimée retourne aux archives (position -1, V2).
          Integer position =
              current.archived() ? null : PositionShift.appendPosition(cards.openCount(source));
          cards.untrash(card, position);
          activity.write(card, caller, "restored", listData(list));
          return Optional.of(detail(card));
        });
  }

  private static Map<String, @Nullable Object> listData(LockedList list) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put("list", list.title());
    return data;
  }

  /** Liste dans la corbeille depuis le contrôle d'accès : 404 (état relu sous verrou). */
  private static void requireNotInTrash(LockedList list) {
    if (list.trashed()) {
      throw new ResourceNotFoundException(DomainMessages.ELEMENT_IN_TRASH);
    }
  }

  /** Carte ou liste dans la corbeille depuis le contrôle d'accès : 404 (état relu sous verrou). */
  private static void requireNotInTrash(LockedList list, LockedCard card) {
    if (card.trashed() || list.trashed()) {
      throw new ResourceNotFoundException(DomainMessages.ELEMENT_IN_TRASH);
    }
  }

  private CardDetailView detail(CardId card) {
    return reads.detail(card).orElseThrow(ResourceNotFoundException::new);
  }

  // ------------------------------------------------------------------ verrous

  /** Travail sous verrou de la liste d'une carte ; vide si la carte a changé de liste. */
  @FunctionalInterface
  private interface LockedWork<R> {
    Optional<R> apply(ListId source);
  }

  /**
   * Exécute le travail dans une transaction ouverte sur le verrou de la liste de la carte. La liste
   * est lue avant la transaction ; si la carte en a changé entre-temps, le travail est repris avec
   * la nouvelle liste.
   */
  private <R> R placed(CardId card, LockedWork<R> work) {
    for (int attempt = 0; attempt < PLACEMENT_ATTEMPTS; attempt++) {
      ListId source = cards.listOf(card).orElseThrow(ResourceNotFoundException::new);
      Supplier<Optional<R>> transaction = () -> work.apply(source);
      Optional<R> done = unitOfWork.inTransaction(transaction);
      if (done.isPresent()) {
        return done.get();
      }
    }
    throw new IllegalStateException("carte déplacée en continu pendant l'opération");
  }

  private ChildAccessView requireList(UserId caller, ListId list) {
    ChildAccessView view = access.list(list, caller);
    policy.requireMemberOfChild(view);
    return view;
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

  /** Verrouille deux listes, par identifiants croissants (B-ADR-4 : jamais d'interblocage). */
  private List<LockedList> lockLists(ListId source, ListId target) {
    List<ListId> ordered =
        List.of(source, target).stream()
            .distinct()
            .sorted(Comparator.comparingInt(ListId::value))
            .toList();
    return lists.lock(ordered);
  }

  private static LockedList find(List<LockedList> locked, ListId list) {
    return locked.stream()
        .filter(candidate -> candidate.id().equals(list))
        .findFirst()
        .orElseThrow(ResourceNotFoundException::new);
  }

  private LockedCard lockCard(CardId card) {
    return cards.lock(card).orElseThrow(ResourceNotFoundException::new);
  }
}
