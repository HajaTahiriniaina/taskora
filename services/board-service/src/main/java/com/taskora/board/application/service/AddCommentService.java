package com.taskora.board.application.service;

import com.taskora.board.application.port.in.AddCommentUseCase;
import com.taskora.board.application.port.in.CommentCreatedView;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.AttachmentKeysPort;
import com.taskora.board.application.port.out.AttachmentWriteDeniedException;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CommentClockPort;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.application.port.out.CommentContext;
import com.taskora.board.application.port.out.CommentContextPort;
import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.RichTextSanitizerPort;
import com.taskora.board.application.port.out.StorageInspectionFailedException;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UnitOfWorkPort.ExtraRetry;
import com.taskora.board.domain.event.CommentPosted;
import com.taskora.board.domain.event.MemberMentioned;
import com.taskora.board.domain.event.NotificationRequested;
import com.taskora.board.domain.event.NotificationTexts;
import com.taskora.board.domain.event.NotificationType;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.exception.StorageUnavailableException;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentContent;
import com.taskora.board.domain.model.CommentFiles;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.CommentMentions;
import com.taskora.board.domain.model.CommentPlainText;
import com.taskora.board.domain.model.CommentRecipients;
import com.taskora.board.domain.model.RichText;
import com.taskora.board.domain.model.StoredObject;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.ChildAccessView;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * {@code addComment} (B-ADR-16 point 3) : accès, corps, valeurs dérivées, clés connues, inspection
 * <b>hors</b> transaction, contexte, puis transaction unique (commentaire, pièces jointes,
 * activités, outbox).
 */
public class AddCommentService implements AddCommentUseCase {
  private static final System.Logger LOG = System.getLogger(AddCommentService.class.getName());

  /**
   * B-ADR-16 point 4 : course sur {@code storage_key} (1062). Aucune 1452 n'est rejouée : la carte
   * est verrouillée {@code FOR UPDATE} avant toute insertion (disparue : 404 sans 1452), un auteur
   * supprimé ne réapparaît pas au rejeu et {@code attachment.comment_id} vise le commentaire inséré
   * dans la même transaction ; {@code JdbcUnitOfWork} ne reprend d'ailleurs 1452 que sur {@code
   * card_label.label_id} et {@code custom_field_value.field_id}.
   */
  private static final Set<ExtraRetry> RETRY = Set.of(ExtraRetry.ATTACHMENT_STORAGE_KEY_DUPLICATE);

  private static final String CONTENT = "content";

  private final ChildAccessQueryPort access;
  private final RequestBodyParser parser;
  private final RichTextSanitizerPort sanitizer;
  private final CommentHtmlPort html;
  private final AttachmentKeysPort keys;
  private final StorageInspectionPort storage;
  private final CommentContextPort context;
  private final CommentCommandPort comments;
  private final ActivityWriterPort activities;
  private final OutboxPort outbox;
  private final UnitOfWorkPort unitOfWork;
  private final CommentClockPort wallClock;
  private final Clock clock;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation (Java pur, {@code config.T4Config}).
   *
   * @param access accès à la carte
   * @param parser analyse du corps (U13)
   * @param sanitizer nettoyeur HTML (B-ADR-7)
   * @param html analyse HTML5 du contenu stocké
   * @param keys clés déjà connues
   * @param storage inspection du stockage
   * @param context contexte de notification
   * @param comments écritures
   * @param activities historique
   * @param outbox outbox
   * @param unitOfWork transaction
   * @param wallClock heure murale de Paris
   * @param clock horloge UTC des événements
   */
  public AddCommentService(
      ChildAccessQueryPort access,
      RequestBodyParser parser,
      RichTextSanitizerPort sanitizer,
      CommentHtmlPort html,
      AttachmentKeysPort keys,
      StorageInspectionPort storage,
      CommentContextPort context,
      CommentCommandPort comments,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UnitOfWorkPort unitOfWork,
      CommentClockPort wallClock,
      Clock clock) {
    this.access = access;
    this.parser = parser;
    this.sanitizer = sanitizer;
    this.html = html;
    this.keys = keys;
    this.storage = storage;
    this.context = context;
    this.comments = comments;
    this.activities = activities;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.wallClock = wallClock;
    this.clock = clock;
  }

  /** Commentaire prêt à écrire : tout ce qui se calcule hors transaction. */
  private record Draft(
      UserId author,
      CardId card,
      BoardId board,
      String content,
      List<CommentFiles.NewFile> files,
      List<UserId> recipients,
      List<UserId> mentioned,
      String message) {}

  @Override
  public CommentCreatedView add(UserId caller, CardId card, byte[] body) {
    ChildAccessView view = access.card(card, caller);
    policy.requireMemberOfChild(view);
    BoardId board = view.boardId();
    if (board == null) {
      throw new ResourceNotFoundException();
    }
    String content = CommentContent.of(parser.parse(body).raw(CONTENT));
    String stored = RichText.clean(content, sanitizer);
    if (stored == null) {
      throw new ValidationException(DomainMessages.COMMENT_EMPTY);
    }
    String plain = CommentPlainText.of(stored);
    List<CommentFiles.Found> retained =
        CommentFiles.retained(CommentFiles.found(html.links(stored)));
    List<CommentFiles.Found> candidates =
        retained.isEmpty()
            ? List.of()
            : CommentFiles.unknown(retained, keys.existing(keysOf(retained)));
    List<CommentFiles.NewFile> files = CommentFiles.toCreate(candidates, inspect(candidates));

    CommentContext ctx = context.load(card, caller);
    List<UserId> mentioned = CommentMentions.mentioned(stored, plain, ctx.members());
    List<UserId> recipients =
        CommentRecipients.of(ctx.assignees(), ctx.creator(), mentioned, caller);
    List<UserId> mentionedOthers =
        mentioned.stream().filter(member -> !member.equals(caller)).toList();
    String message = NotificationTexts.cardComment(ctx.authorName(), ctx.cardTitle(), plain);
    Draft draft =
        new Draft(caller, card, board, stored, files, recipients, mentionedOthers, message);
    try {
      return unitOfWork.inTransaction(RETRY, () -> write(draft));
    } catch (AttachmentWriteDeniedException e) {
      // Ni contenu, ni nom de fichier, ni clé (B-ADR-16 point 8).
      LOG.log(
          System.Logger.Level.ERROR,
          "Commentaire refusé (503) : droit INSERT sur attachment absent"
              + " (BOARD_GRANT_COMMENT_FILES), carte {0}",
          String.valueOf(card.value()));
      throw new StorageUnavailableException();
    }
  }

  /** Inspection du stockage, hors transaction ; aucun appel sans clé inconnue. */
  private Map<String, Optional<StoredObject>> inspect(List<CommentFiles.Found> candidates) {
    if (candidates.isEmpty()) {
      return Map.of();
    }
    try {
      return storage.inspect(keysOf(candidates));
    } catch (StorageInspectionFailedException e) {
      LOG.log(
          System.Logger.Level.WARNING,
          "Inspection du stockage impossible, commentaire refusé (503) : {0}",
          String.valueOf(e.getMessage()));
      throw new StorageUnavailableException();
    }
  }

  private CommentCreatedView write(Draft draft) {
    CardId card = draft.card();
    UserId author = draft.author();
    if (!comments.lockCard(card)) {
      throw new ResourceNotFoundException();
    }
    List<CommentFiles.NewFile> files = stillUnknown(draft.files());
    LocalDateTime now = wallClock.now();
    CommentId comment = comments.insertComment(card, author, draft.content(), now);
    List<Integer> attachmentIds = new ArrayList<>();
    for (CommentFiles.NewFile file : files) {
      attachmentIds.add(comments.insertAttachment(card, author, comment, file, now));
      activities.write(card, author, "attachment", nameData(file.name()), now);
    }
    Instant occurred = clock.instant();
    for (List<UserId> batch : CommentRecipients.batches(draft.recipients())) {
      outbox.append(
          new NotificationRequested(
              UUID.randomUUID(),
              NotificationType.CARD_COMMENT,
              author,
              batch,
              draft.message(),
              draft.board(),
              card));
    }
    outbox.append(
        new CommentPosted(
            UUID.randomUUID(),
            occurred,
            draft.board(),
            author,
            card,
            comment,
            List.copyOf(attachmentIds)));
    if (!draft.mentioned().isEmpty()) {
      outbox.append(
          new MemberMentioned(
              UUID.randomUUID(),
              occurred,
              draft.board(),
              author,
              card,
              comment,
              draft.mentioned()));
    }
    return comments.created(comment);
  }

  /**
   * Relecture des clés connues dans la transaction : une clé devenue connue depuis la pré-lecture
   * (écrivain concurrent) n'est pas recréée.
   */
  private List<CommentFiles.NewFile> stillUnknown(List<CommentFiles.NewFile> files) {
    if (files.isEmpty()) {
      return files;
    }
    Set<String> known = keys.existing(files.stream().map(CommentFiles.NewFile::key).toList());
    if (known.isEmpty()) {
      return files;
    }
    return files.stream()
        .filter(f -> known.stream().noneMatch(k -> CommentFiles.sameKey(k, f.key())))
        .toList();
  }

  private static List<String> keysOf(List<CommentFiles.Found> found) {
    return found.stream().map(CommentFiles.Found::key).toList();
  }

  /** {@code ['name' => $a->getName()]} (R5 : encodé par {@code PhpJsonEncoder}). */
  private static Map<String, @Nullable Object> nameData(String name) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put("name", name);
    return data;
  }
}
