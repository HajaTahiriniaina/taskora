package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CommentCommandPort;
import com.taskora.board.application.port.out.CommentFileKeysPort;
import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.event.StorageKeysReleased;
import com.taskora.board.domain.exception.ForbiddenException;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CommentId;
import com.taskora.board.domain.model.HtmlLink;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.ChildAccessView;
import com.taskora.board.domain.policy.CommentAccessView;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/**
 * SC-COMMENT-009 révisé, SC-COMMENT-024 (unitaire) — libération des fichiers à la suppression d'un
 * commentaire : ordre verrou, lectures, suppression, contrôle des usages, message ; clés des lignes
 * puis clés citées, sans la coupe à 50 ; clé encore utilisée ou hors motif jamais publiée ; aucun
 * message sans clé, sur un refus ou si le commentaire a disparu.
 */
class DeleteCommentServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private static final UserId CARLA = new UserId(3);
  private static final CardId CARD = new CardId(41);
  private static final BoardId BOARD = new BoardId(7);
  private static final CommentId COMMENT = new CommentId(500);

  private static final String ORIGINAL = key(1, "/devis.pdf");
  private static final String THUMB = key(2, "/thumb.webp");
  private static final String PREVIEW = key(3, "/apercu.pdf");
  private static final String CITED = key(4, ".png");

  private final ChildAccessQueryPort access = mock(ChildAccessQueryPort.class);
  private final CommentCommandPort comments = mock(CommentCommandPort.class);
  private final CommentFileKeysPort files = mock(CommentFileKeysPort.class);
  private final CommentHtmlPort html = mock(CommentHtmlPort.class);
  private final OutboxPort outbox = mock(OutboxPort.class);
  private final UnitOfWorkPort unitOfWork = mock(UnitOfWorkPort.class);

  private static String key(int n, String suffix) {
    return "2026/12/" + hex(n) + suffix;
  }

  private static String hex(int n) {
    return String.format("%032x", n);
  }

  private DeleteCommentService service() {
    return new DeleteCommentService(
        access, comments, files, html, outbox, unitOfWork, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private void author(UserId author) {
    when(access.comment(COMMENT, CARLA))
        .thenReturn(
            new CommentAccessView(
                new ChildAccessView(true, BOARD, Role.MEMBER, false, false, false, false, false),
                author,
                CARD));
  }

  private void cites(String... keys) {
    List<HtmlLink> links = new ArrayList<>();
    for (String key : keys) {
      links.add(new HtmlLink(false, "/uploads/" + key, "fichier"));
    }
    when(html.links("contenu")).thenReturn(links);
  }

  private List<StorageKeysReleased> released(int messages) {
    ArgumentCaptor<StorageKeysReleased> captor = ArgumentCaptor.forClass(StorageKeysReleased.class);
    verify(outbox, times(messages)).append(captor.capture());
    return captor.getAllValues();
  }

  @BeforeEach
  @SuppressWarnings("unchecked")
  void ports() {
    author(CARLA);
    when(comments.lockCard(CARD)).thenReturn(true);
    when(comments.deleteComment(COMMENT)).thenReturn(true);
    when(files.content(COMMENT)).thenReturn(Optional.of("contenu"));
    when(files.attachments(COMMENT)).thenReturn(List.of());
    when(files.stillUsed(anyCollection())).thenReturn(Set.of());
    when(html.links(anyString())).thenReturn(List.of());
    doAnswer(i -> ((Supplier<?>) i.getArgument(0)).get())
        .when(unitOfWork)
        .inTransaction(any(Supplier.class));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — verrou de la carte, lectures, suppression, usages, puis message : clés des lignes puis clés citées, sans doublon")
  void orderAndMessage() {
    when(files.attachments(COMMENT))
        .thenReturn(List.of(new AttachmentFileKeys(1, ORIGINAL, THUMB, PREVIEW)));
    cites(ORIGINAL, CITED);

    service().delete(CARLA, COMMENT);

    StorageKeysReleased message = released(1).getFirst();
    assertThat(message.keys()).containsExactly(ORIGINAL, THUMB, PREVIEW, CITED);
    assertThat(message.boardId()).isEqualTo(BOARD);
    assertThat(message.occurredAt()).isEqualTo(NOW);
    InOrder order = inOrder(comments, files, outbox);
    order.verify(comments).lockCard(CARD);
    order.verify(files).attachments(COMMENT);
    order.verify(comments).deleteComment(COMMENT);
    order.verify(files).stillUsed(anyCollection());
    order.verify(outbox).append(any(StorageKeysReleased.class));
  }

  @Test
  @DisplayName("SC-COMMENT-024 — une seule recherche d'usages, par identifiant d'objet distinct")
  void singleLookupByObjectId() {
    cites(ORIGINAL, CITED, key(4, "/autre-nom.png"));
    service().delete(CARLA, COMMENT);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
    verify(files, times(1)).stillUsed(ids.capture());
    assertThat(ids.getValue()).containsExactlyInAnyOrder(hex(1), hex(4));
  }

  @Test
  @DisplayName("SC-COMMENT-024 — clé encore utilisée ailleurs : retirée, les autres sont publiées")
  void usedKeyKept() {
    when(files.attachments(COMMENT))
        .thenReturn(List.of(new AttachmentFileKeys(1, ORIGINAL, THUMB, null)));
    when(files.stillUsed(anyCollection())).thenReturn(Set.of(hex(1)));
    service().delete(CARLA, COMMENT);
    assertThat(released(1).getFirst().keys()).containsExactly(THUMB);
  }

  @Test
  @DisplayName("SC-COMMENT-024 — toutes les clés encore utilisées : aucun message")
  void allUsedNoMessage() {
    cites(CITED);
    when(files.stillUsed(anyCollection())).thenReturn(Set.of(hex(4)));
    service().delete(CARLA, COMMENT);
    verify(comments).deleteComment(COMMENT);
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName("SC-COMMENT-009 — commentaire sans fichier : ni recherche d'usages, ni message")
  void noFile() {
    service().delete(CARLA, COMMENT);
    verify(comments).deleteComment(COMMENT);
    verify(files, never()).stillUsed(anyCollection());
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — clé de ligne hors motif, vide ou « 0 » : jamais publiée (usage invérifiable, on garde)")
  void nonConformingKeysKept() {
    when(files.attachments(COMMENT))
        .thenReturn(
            List.of(
                new AttachmentFileKeys(1, "ancien/fichier.pdf", "0", ""),
                new AttachmentFileKeys(2, ORIGINAL + "\n", ORIGINAL, null)));
    service().delete(CARLA, COMMENT);
    assertThat(released(1).getFirst().keys()).containsExactly(ORIGINAL);
  }

  @Test
  @DisplayName("SC-COMMENT-024 — 60 fichiers cités : les 60 sont publiés (pas de coupe à 50)")
  void noCutAtFifty() {
    String[] keys = IntStream.range(100, 160).mapToObj(n -> key(n, ".png")).toArray(String[]::new);
    cites(keys);
    service().delete(CARLA, COMMENT);
    assertThat(released(1).getFirst().keys()).containsExactly(keys);
  }

  @Test
  @DisplayName("SC-COMMENT-024 — plus de 5 000 clés : plusieurs messages, eventId distincts")
  void splitMessages() {
    String[] keys = IntStream.range(0, 5_001).mapToObj(n -> key(n, ".png")).toArray(String[]::new);
    cites(keys);
    service().delete(CARLA, COMMENT);
    List<StorageKeysReleased> messages = released(2);
    assertThat(messages.getFirst().keys()).hasSize(5_000);
    assertThat(messages.get(1).keys()).containsExactly(keys[5_000]);
    assertThat(messages.getFirst().eventId()).isNotEqualTo(messages.get(1).eventId());
  }

  @Test
  @DisplayName("SC-COMMENT-024 — commentaire disparu sous le verrou : 404, aucun message")
  void vanished() {
    cites(CITED);
    when(comments.deleteComment(COMMENT)).thenReturn(false);
    Throwable t = catchThrowable(() -> service().delete(CARLA, COMMENT));
    assertThat(t).isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName("SC-COMMENT-016 — ni auteur ni gestionnaire : 403, ni transaction ni lecture de clé")
  void forbidden() {
    author(new UserId(9));
    Throwable t = catchThrowable(() -> service().delete(CARLA, COMMENT));
    assertThat(t).isInstanceOf(ForbiddenException.class);
    verifyNoInteractions(unitOfWork, files, outbox);
  }
}
