package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.board.adapter.out.html.OwaspRichTextSanitizer;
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
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.StorageInspectionFailedException;
import com.taskora.board.application.port.out.StorageInspectionPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UnitOfWorkPort.ExtraRetry;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.exception.StorageUnavailableException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentFiles;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.HtmlLink;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.StoredObject;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.ChildAccessView;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * SC-COMMENT-013, SC-COMMENT-017, SC-COMMENT-022 (unitaire) — ordre d'exécution de {@link
 * AddCommentService} (B-ADR-16 point 3) par ses ports simulés : accès avant le corps ; aucun appel
 * au stockage ni transaction sur un refus ; inspection AVANT la transaction et jamais pendant ;
 * aucune clé inconnue → aucune inspection ; échec d'inspection ou droit 1142 → 503 ({@link
 * StorageUnavailableException}), rien d'écrit.
 */
class AddCommentServiceTest {
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef/devis.pdf";
  private static final UserId CARLA = new UserId(3);
  private static final CardId CARD = new CardId(41);
  private static final byte[] BODY = "{}".getBytes(StandardCharsets.UTF_8);

  private final ChildAccessQueryPort access = mock(ChildAccessQueryPort.class);
  private final RequestBodyParser parser = mock(RequestBodyParser.class);
  private final CommentHtmlPort html = mock(CommentHtmlPort.class);
  private final AttachmentKeysPort keys = mock(AttachmentKeysPort.class);
  private final StorageInspectionPort storage = mock(StorageInspectionPort.class);
  private final CommentContextPort context = mock(CommentContextPort.class);
  private final CommentCommandPort comments = mock(CommentCommandPort.class);
  private final ActivityWriterPort activities = mock(ActivityWriterPort.class);
  private final OutboxPort outbox = mock(OutboxPort.class);
  private final UnitOfWorkPort unitOfWork = mock(UnitOfWorkPort.class);
  private final CommentClockPort wallClock = mock(CommentClockPort.class);
  private final List<String> events = new ArrayList<>();
  private boolean inTransaction;

  private AddCommentService service() {
    return new AddCommentService(
        access,
        parser,
        new OwaspRichTextSanitizer(),
        html,
        keys,
        storage,
        context,
        comments,
        activities,
        outbox,
        unitOfWork,
        wallClock,
        Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC));
  }

  @SuppressWarnings("unchecked")
  private Object runInTransaction(Supplier<?> work) {
    events.add("début transaction");
    inTransaction = true;
    try {
      return work.get();
    } finally {
      inTransaction = false;
      events.add("fin transaction");
    }
  }

  @BeforeEach
  @SuppressWarnings("unchecked")
  void ports() {
    when(access.card(CARD, CARLA))
        .thenReturn(
            new ChildAccessView(
                true, new BoardId(7), Role.MEMBER, false, false, false, false, false));
    when(parser.parse(any()))
        .thenReturn(
            new ParsedBody(
                Map.of(
                    "content", "<p>t4-secret-x <a href=\"/uploads/" + KEY + "\">devis</a></p>")));
    when(html.links(anyString()))
        .thenReturn(List.of(new HtmlLink(false, "/uploads/" + KEY, "devis")));
    when(keys.existing(anyCollection())).thenReturn(Set.of());
    when(storage.inspect(anyList()))
        .thenAnswer(i -> {
          events.add("inspection");
          assertThat(inTransaction).as("aucun appel réseau dans une transaction").isFalse();
          return Map.of(KEY, Optional.of(new StoredObject("application/pdf", 10)));
        });
    when(context.load(any(), any()))
        .thenReturn(
            new CommentContext(
                new BoardId(7),
                "Carte",
                List.of(new UserId(4)),
                new UserId(2),
                List.of(),
                "Carla"));
    when(wallClock.now()).thenReturn(LocalDateTime.of(2026, 11, 27, 11, 0));
    when(comments.lockCard(any())).thenReturn(true);
    when(comments.insertComment(any(), any(), anyString(), any())).thenReturn(new CommentId(500));
    when(comments.insertAttachment(any(), any(), any(), any(), any())).thenReturn(900);
    doAnswer(i -> runInTransaction(i.getArgument(0)))
        .when(unitOfWork)
        .inTransaction(any(Supplier.class));
    doAnswer(i -> runInTransaction(i.getArgument(1)))
        .when(unitOfWork)
        .inTransaction(any(Set.class), any(Supplier.class));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 — l'inspection précède la transaction et n'a jamais lieu pendant ; écritures dans la transaction")
  void inspectionBeforeTransaction() {
    service().add(CARLA, CARD, BODY);
    assertThat(events).containsSubsequence("inspection", "début transaction", "fin transaction");
    assertThat(events.stream().filter("inspection"::equals)).hasSize(1);
    verify(storage).inspect(List.of(KEY));
    verify(comments).insertAttachment(any(), any(), any(), any(CommentFiles.NewFile.class), any());
  }

  @Test
  @DisplayName(
      "SC-COMMENT-017 — carte inexistante ou non-membre : 404, ni analyse du corps, ni inspection, ni transaction")
  void refusalBeforeBody() {
    when(access.card(CARD, CARLA)).thenReturn(ChildAccessView.missing());
    Throwable t = catchThrowable(() -> service().add(CARLA, CARD, BODY));
    assertThat(t).isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(parser, storage, unitOfWork, comments, outbox, activities);
  }

  @Test
  @DisplayName("SC-COMMENT-013 — clés toutes connues : aucune inspection")
  void knownKeysNotInspected() {
    when(keys.existing(anyCollection())).thenReturn(Set.of(KEY));
    service().add(CARLA, CARD, BODY);
    verify(storage, never()).inspect(anyList());
    verify(comments, never()).insertAttachment(any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 — inspection impossible → StorageUnavailableException (503), aucune transaction ni écriture")
  void inspectionFailure() {
    when(storage.inspect(anyList())).thenThrow(new StorageInspectionFailedException("délai"));
    Throwable t = catchThrowable(() -> service().add(CARLA, CARD, BODY));
    assertThat(t)
        .isInstanceOf(StorageUnavailableException.class)
        .hasMessage(StorageUnavailableException.MESSAGE);
    verifyNoInteractions(unitOfWork, comments, outbox, activities);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-022 — droit INSERT absent sur attachment (1142) → StorageUnavailableException (503)")
  void insertDenied() {
    when(comments.insertAttachment(any(), any(), any(), any(), any()))
        .thenThrow(new AttachmentWriteDeniedException(new RuntimeException("1142")));
    Throwable t = catchThrowable(() -> service().add(CARLA, CARD, BODY));
    assertThat(t)
        .isInstanceOf(StorageUnavailableException.class)
        .hasMessage(StorageUnavailableException.MESSAGE);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-013 (m4) — addComment passe exactement {ATTACHMENT_STORAGE_KEY_DUPLICATE} à UnitOfWorkPort : aucune reprise 1452, aucune autre")
  @SuppressWarnings("unchecked")
  void retrySetIsExactlyStorageKeyDuplicate() {
    service().add(CARLA, CARD, BODY);

    ArgumentCaptor<Set<ExtraRetry>> extra = ArgumentCaptor.forClass(Set.class);
    verify(unitOfWork).inTransaction(extra.capture(), any(Supplier.class));
    assertThat(extra.getValue()).isEqualTo(EnumSet.of(ExtraRetry.ATTACHMENT_STORAGE_KEY_DUPLICATE));
    assertThat(extra.getValue()).doesNotContain(ExtraRetry.FOREIGN_KEY);
    verify(unitOfWork, never()).inTransaction(any(Supplier.class));
  }
}
