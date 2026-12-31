package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.application.port.out.FileUsagePort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.TrashPurgeCommandPort;
import com.taskora.board.application.port.out.TrashPurgeCommandPort.LockedItem;
import com.taskora.board.application.port.out.TrashPurgeCommandPort.Removed;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.event.DomainEvent;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.event.StorageKeysReleased;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.HtmlLink;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/**
 * SC-TRASH-020 à 022 (unitaire) — cœur de la purge : candidats (pièces jointes puis textes) lus
 * avant la suppression, usages cherchés une fois après elle, clé encore utilisée ou hors motif
 * jamais publiée, compteurs égaux aux clés publiées.
 */
class TrashPurgerTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private static final LocalDateTime BOUND = LocalDateTime.parse("2026-12-01T11:00:00");
  private static final String ORIGINAL = key(1, "/devis.pdf");
  private static final String THUMB = key(2, "/thumb.webp");
  private static final String PREVIEW = key(3, "/apercu.pdf");
  private static final String CITED = key(4, ".png");

  private final TrashPurgeCommandPort commands = mock(TrashPurgeCommandPort.class);
  private final FileUsagePort usages = mock(FileUsagePort.class);
  private final CommentHtmlPort html = mock(CommentHtmlPort.class);
  private final OutboxPort outbox = mock(OutboxPort.class);
  private final UnitOfWorkPort unitOfWork = mock(UnitOfWorkPort.class);

  private static String hex(int n) {
    return String.format("%032x", n);
  }

  private static String key(int n, String suffix) {
    return "2026/12/" + hex(n) + suffix;
  }

  @BeforeEach
  @SuppressWarnings("unchecked")
  void ports() {
    when(commands.lock(any(), anyInt(), any(), any()))
        .thenAnswer(i ->
            Optional.of(
                new LockedItem(i.getArgument(0), 21, 11, i.getArgument(0) == PurgeTarget.BOARD)));
    when(commands.readKeys(any())).thenReturn(List.of());
    when(commands.readTexts(any())).thenReturn(List.of());
    when(commands.delete(any())).thenReturn(new Removed(0, 0));
    when(usages.stillUsed(anyCollection())).thenReturn(Set.of());
    doAnswer(i -> ((Supplier<?>) i.getArgument(0)).get())
        .when(unitOfWork)
        .inTransaction(any(Supplier.class));
  }

  private TrashPurger.Purged purge(PurgeTarget target) {
    return new TrashPurger(
            commands, usages, html, outbox, unitOfWork, Clock.fixed(NOW, ZoneOffset.UTC))
        .purge(target, 21, PurgeMode.SCHEDULE, PurgeTrigger.SCHEDULE, null, BOUND)
        .orElseThrow();
  }

  private void attachment(String original, String thumb, String preview) {
    when(commands.readKeys(any()))
        .thenReturn(List.of(new AttachmentFileKeys(1, original, thumb, preview)));
  }

  private void text(String... keys) {
    when(commands.readTexts(any())).thenReturn(List.of("texte"));
    when(html.links("texte"))
        .thenReturn(
            java.util.Arrays.stream(keys)
                .map(k -> new HtmlLink(true, "/uploads/" + k, ""))
                .toList());
  }

  private List<StorageKeysReleased> released(int messages) {
    ArgumentCaptor<StorageKeysReleased> captor = ArgumentCaptor.forClass(StorageKeysReleased.class);
    verify(outbox, times(messages)).append(captor.capture());
    return captor.getAllValues();
  }

  @ParameterizedTest
  @EnumSource(PurgeTarget.class)
  @DisplayName(
      "SC-TRASH-021 — carte, liste, tableau : lectures, suppression, usages, puis message ; pièces jointes puis fichiers cités, sans doublon")
  void orderAndMessage(PurgeTarget target) {
    attachment(ORIGINAL, THUMB, PREVIEW);
    text(ORIGINAL, CITED);

    TrashPurger.Purged purged = purge(target);

    StorageKeysReleased message = released(1).getFirst();
    assertThat(message.keys()).containsExactly(ORIGINAL, THUMB, PREVIEW, CITED);
    assertThat(message.boardId()).isEqualTo(new BoardId(11));
    assertThat(message.occurredAt()).isEqualTo(NOW);
    assertThat(purged.keys()).isEqualTo(4);
    assertThat(purged.messages()).isOne();
    InOrder order = inOrder(commands, usages, outbox);
    order.verify(commands).readKeys(any());
    order.verify(commands).readTexts(any());
    order.verify(commands).delete(any());
    order.verify(usages).stillUsed(anyCollection());
    order.verify(outbox).append(any(StorageKeysReleased.class));
    order.verify(outbox).append(any(DomainEvent.class));
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — clé encore utilisée ailleurs : retirée ; les compteurs ne comptent que les clés publiées")
  void usedKeyKept() {
    attachment(ORIGINAL, THUMB, null);
    when(usages.stillUsed(anyCollection())).thenReturn(Set.of(hex(1)));
    TrashPurger.Purged purged = purge(PurgeTarget.CARD);
    assertThat(released(1).getFirst().keys()).containsExactly(THUMB);
    assertThat(purged.keys()).isOne();
    assertThat(purged.messages()).isOne();
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — toutes les clés encore utilisées : aucun message, compteurs à zéro, événement écrit")
  void allUsed() {
    attachment(ORIGINAL, null, null);
    when(usages.stillUsed(anyCollection())).thenReturn(Set.of(hex(1)));
    TrashPurger.Purged purged = purge(PurgeTarget.LIST);
    verify(outbox, never()).append(any(StorageKeysReleased.class));
    verify(outbox).append(any(DomainEvent.class));
    assertThat(purged.keys()).isZero();
    assertThat(purged.messages()).isZero();
  }

  @Test
  @DisplayName("SC-TRASH-020 — une seule recherche d'usages, par identifiant d'objet distinct")
  void singleLookup() {
    attachment(ORIGINAL, THUMB, null);
    text(ORIGINAL, CITED, key(4, "/autre-nom.png"));
    purge(PurgeTarget.BOARD);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
    verify(usages, times(1)).stillUsed(ids.capture());
    assertThat(ids.getValue()).containsExactlyInAnyOrder(hex(1), hex(2), hex(4));
  }

  @Test
  @DisplayName("SC-TRASH-020 — aucun fichier : ni recherche d'usages, ni message")
  void noCandidate() {
    TrashPurger.Purged purged = purge(PurgeTarget.CARD);
    verifyNoInteractions(usages);
    verify(outbox, never()).append(any(StorageKeysReleased.class));
    assertThat(purged.keys()).isZero();
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — clé hors motif, vide ou « 0 » : jamais publiée (usage invérifiable, on garde)")
  void nonConformingKeysKept() {
    attachment("ancien/fichier.pdf", "0", ORIGINAL);
    assertThat(purge(PurgeTarget.CARD).keys()).isOne();
    assertThat(released(1).getFirst().keys()).containsExactly(ORIGINAL);
  }

  @Test
  @DisplayName("SC-TRASH-021 — 5 001 fichiers cités : deux messages, compteurs exacts")
  void splitMessages() {
    text(IntStream.range(0, 5_001).mapToObj(n -> key(n, ".png")).toArray(String[]::new));
    TrashPurger.Purged purged = purge(PurgeTarget.BOARD);
    assertThat(released(2)).extracting(m -> m.keys().size()).containsExactly(5_000, 1);
    assertThat(purged.keys()).isEqualTo(5_001);
    assertThat(purged.messages()).isEqualTo(2);
  }

  @Test
  @DisplayName("SC-TRASH-020 — élément restauré avant le verrou : aucune lecture, aucun message")
  void notPurgeable() {
    when(commands.lock(any(), anyInt(), any(), any())).thenReturn(Optional.empty());
    Optional<TrashPurger.Purged> purged =
        new TrashPurger(
                commands, usages, html, outbox, unitOfWork, Clock.fixed(NOW, ZoneOffset.UTC))
            .purge(PurgeTarget.CARD, 21, PurgeMode.SCHEDULE, PurgeTrigger.SCHEDULE, null, BOUND);
    assertThat(purged).isEmpty();
    verifyNoInteractions(usages, outbox);
  }
}
