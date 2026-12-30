package com.taskora.board.application.service;

import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.UpdateCardUseCase;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.CardEditorPort;
import com.taskora.board.application.port.out.CardEditorPort.AttachmentRef;
import com.taskora.board.application.port.out.CardEditorPort.CardColumn;
import com.taskora.board.application.port.out.CardEditorPort.CardState;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.RichTextSanitizerPort;
import com.taskora.board.application.port.out.ThumbnailPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UnitOfWorkPort.ExtraRetry;
import com.taskora.board.application.port.out.UserDirectoryPort;
import com.taskora.board.domain.event.NotificationRequested;
import com.taskora.board.domain.event.NotificationTexts;
import com.taskora.board.domain.event.NotificationType;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardActivityDiff;
import com.taskora.board.domain.model.CardActivityDiff.CardSnapshot;
import com.taskora.board.domain.model.CardActivityDiff.CoverImage;
import com.taskora.board.domain.model.CardActivityDiff.LabelSnapshot;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.model.UserSummary;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.ChildAccessView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Modification d'une carte ({@code CardController::update} de Symfony, corrigé par E8, E22, E23,
 * E26, E31, E32). Ordre : politique d'accès (B-ADR-3) → corps → toutes les validations → écritures
 * (UPDATE partiel, étiquettes, historique, notification), dans une seule transaction.
 *
 * <p>La miniature de l'image de couverture est demandée à attachment-service <b>avant</b> la
 * transaction qui écrit (B-ADR-4 point 5) : un premier passage, sans écriture, valide tout et
 * désigne l'image ; si une miniature est à demander, l'appel se fait hors transaction, puis le cas
 * d'utilisation est rejoué. Un échec de la génération laisse l'original servir de couverture.
 */
public class UpdateCardService implements UpdateCardUseCase {
  /** Au plus deux appels de miniature : l'image choisie ne change pas entre deux passages. */
  private static final int MAX_PASSES = 3;

  private final UnitOfWorkPort unitOfWork;
  private final ChildAccessQueryPort access;
  private final CardEditorPort cards;
  private final ActivityWriterPort activities;
  private final OutboxPort outbox;
  private final UserDirectoryPort users;
  private final CardReadModelPort reads;
  private final RequestBodyParser parser;
  private final ThumbnailPort thumbnails;
  private final RichTextSanitizerPort sanitizer;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transactions
   * @param access données d'accès aux ressources enfants
   * @param cards écritures de cartes
   * @param activities historique
   * @param outbox outbox transactionnelle
   * @param users lecture de {@code taskora.user} (nom de l'acteur)
   * @param reads fiche renvoyée
   * @param parser analyse du corps
   * @param thumbnails miniature (attachment-service)
   * @param sanitizer nettoyeur HTML des descriptions
   */
  public UpdateCardService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      CardEditorPort cards,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UserDirectoryPort users,
      CardReadModelPort reads,
      RequestBodyParser parser,
      ThumbnailPort thumbnails,
      RichTextSanitizerPort sanitizer) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.cards = cards;
    this.activities = activities;
    this.outbox = outbox;
    this.users = users;
    this.reads = reads;
    this.parser = parser;
    this.thumbnails = thumbnails;
    this.sanitizer = sanitizer;
  }

  @Override
  public CardDetailView update(UserId caller, CardId card, byte[] rawBody) {
    Set<Integer> thumbnailRequested = new HashSet<>();
    for (int pass = 1; ; pass++) {
      boolean force = pass == MAX_PASSES;
      // 1452 rejouable sur la seule clé card_label.label_id (B-ADR-15 point 4) : étiquette
      // supprimée par Symfony entre la lecture et l'insertion dans card_label ; au rejeu,
      // l'étiquette disparue est ignorée. Toute autre 1452 est définitive.
      Pass result =
          unitOfWork.inTransaction(
              Set.of(ExtraRetry.FOREIGN_KEY),
              () -> run(caller, card, rawBody, thumbnailRequested, force));
      switch (result) {
        case Done done -> {
          return done.detail();
        }
        case NeedsThumbnail needs -> {
          thumbnailRequested.add(needs.attachment());
          thumbnails.ensureThumbnail(needs.attachment());
        }
      }
    }
  }

  /** Issue d'un passage dans une transaction. */
  private sealed interface Pass permits Done, NeedsThumbnail {}

  /**
   * Écritures faites.
   *
   * @param detail fiche renvoyée
   */
  private record Done(CardDetailView detail) implements Pass {}

  /**
   * Rien n'est écrit : la miniature de cette image doit d'abord être demandée à attachment-service.
   *
   * @param attachment image choisie comme couverture
   */
  private record NeedsThumbnail(int attachment) implements Pass {}

  private Pass run(
      UserId caller, CardId card, byte[] rawBody, Set<Integer> thumbnailRequested, boolean force) {
    ChildAccessView view = access.card(card, caller);
    policy.requireMemberOfChild(view);
    ParsedBody body = parser.parse(rawBody);
    BoardId board = view.boardId();
    if (board == null) {
      throw new ResourceNotFoundException();
    }
    CardState before = cards.lock(card).orElseThrow(ResourceNotFoundException::new);
    CardPatch patch = CardPatch.parse(body, board, card, cards, sanitizer);

    AttachmentRef image = patch.coverImage().value();
    if (image != null && !force && !thumbnailRequested.contains(image.id())) {
      // Rien n'a été écrit : la transaction se termine, attachment-service est appelé hors
      // transaction.
      return new NeedsThumbnail(image.id());
    }

    // Les étiquettes ne sont lues (et verrouillées) que si la requête les remplace.
    List<LabelSnapshot> beforeLabels = patch.labels() == null ? List.of() : cards.labelsOf(card);
    CardSnapshot snapshotBefore = snapshot(before, beforeLabels);
    CardSnapshot snapshotAfter = apply(before, beforeLabels, patch);
    write(caller, card, before, beforeLabels, snapshotAfter, patch);
    activities.writeAll(card, caller, CardActivityDiff.diff(snapshotBefore, snapshotAfter));
    notifyDue(caller, card, board, snapshotBefore, snapshotAfter, patch);
    return new Done(reads.detail(card).orElseThrow(ResourceNotFoundException::new));
  }

  private static CardSnapshot snapshot(CardState state, List<LabelSnapshot> labels) {
    return new CardSnapshot(
        state.title(),
        state.description(),
        state.dueDate(),
        state.completed(),
        state.cover(),
        state.priority(),
        state.coverImage(),
        labels);
  }

  /**
   * État après les champs de Symfony, dans son ordre : une couleur efface l'image, et inversement.
   */
  private static CardSnapshot apply(CardState before, List<LabelSnapshot> labels, CardPatch patch) {
    String cover = before.cover();
    CoverImage coverImage = before.coverImage();
    if (patch.cover().present()) {
      cover = patch.cover().value();
      coverImage = null;
    }
    if (patch.coverImage().present()) {
      AttachmentRef image = patch.coverImage().value();
      if (image != null) {
        cover = null;
        coverImage = new CoverImage(image.id(), image.name());
      } else {
        coverImage = null;
      }
    }
    return new CardSnapshot(
        patch.title() != null ? patch.title() : before.title(),
        patch.description().present() ? patch.description().value() : before.description(),
        patch.dueDate() != null ? patch.dueDate().instant() : before.dueDate(),
        patch.completed() != null ? patch.completed() : before.completed(),
        cover,
        patch.priority() != null ? patch.priority() : before.priority(),
        coverImage,
        patch.labels() != null ? patch.labels() : labels);
  }

  /** Écrit seulement ce qui change : colonnes de {@code card}, puis étiquettes. */
  private void write(
      UserId caller,
      CardId card,
      CardState before,
      List<LabelSnapshot> beforeLabels,
      CardSnapshot after,
      CardPatch patch) {
    Map<CardColumn, @Nullable Object> changes = new EnumMap<>(CardColumn.class);
    if (!before.title().equals(after.title())) {
      changes.put(CardColumn.TITLE, after.title());
    }
    if (!Objects.equals(before.description(), after.description())) {
      changes.put(CardColumn.DESCRIPTION, after.description());
    }
    if (!Objects.equals(seconds(before.dueDate()), seconds(after.dueDate()))) {
      changes.put(CardColumn.DUE_DATE, after.dueDate());
    }
    if (before.completed() != after.completed()) {
      changes.put(CardColumn.COMPLETED, after.completed());
    }
    if (!Objects.equals(before.cover(), after.cover())) {
      changes.put(CardColumn.COVER, after.cover());
    }
    if (!Objects.equals(imageId(before.coverImage()), imageId(after.coverImage()))) {
      changes.put(CardColumn.COVER_ATTACHMENT_ID, imageId(after.coverImage()));
    }
    if (!before.priority().equals(after.priority())) {
      changes.put(CardColumn.PRIORITY, after.priority());
    }
    if (!changes.isEmpty()) {
      cards.update(card, changes);
    }
    if (patch.labels() != null) {
      changeLabels(card, beforeLabels, after.labels());
    }
  }

  private void changeLabels(CardId card, List<LabelSnapshot> before, List<LabelSnapshot> after) {
    Set<Integer> beforeIds = new HashSet<>();
    before.forEach(l -> beforeIds.add(l.id()));
    Set<Integer> afterIds = new HashSet<>();
    after.forEach(l -> afterIds.add(l.id()));
    List<Integer> removed = new ArrayList<>();
    for (LabelSnapshot label : before) {
      if (!afterIds.contains(label.id())) {
        removed.add(label.id());
      }
    }
    List<Integer> added = new ArrayList<>();
    for (LabelSnapshot label : after) {
      if (!beforeIds.contains(label.id())) {
        added.add(label.id());
      }
    }
    if (!removed.isEmpty() || !added.isEmpty()) {
      cards.changeLabels(card, removed, added);
    }
  }

  /**
   * {@code card_due} aux assignés, sauf l'acteur, seulement si l'échéance est fixée à un autre
   * instant (E32) ; jamais pour un retrait.
   */
  private void notifyDue(
      UserId caller,
      CardId card,
      BoardId board,
      CardSnapshot before,
      CardSnapshot after,
      CardPatch patch) {
    Instant due = after.dueDate();
    if (patch.dueDate() == null
        || due == null
        || Objects.equals(seconds(before.dueDate()), seconds(due))) {
      return;
    }
    List<UserId> recipients =
        cards.assigneesOf(card).stream().filter(user -> !user.equals(caller)).toList();
    if (recipients.isEmpty()) {
      return;
    }
    String actorName = users.findById(caller).map(UserSummary::name).orElse("Quelqu'un");
    outbox.append(
        new NotificationRequested(
            UUID.randomUUID(),
            NotificationType.CARD_DUE,
            caller,
            recipients,
            NotificationTexts.cardDue(actorName, after.title(), due),
            board,
            card));
  }

  private static @Nullable Long seconds(@Nullable Instant instant) {
    return instant == null ? null : instant.getEpochSecond();
  }

  private static @Nullable Integer imageId(@Nullable CoverImage image) {
    return image == null ? null : image.id();
  }
}
