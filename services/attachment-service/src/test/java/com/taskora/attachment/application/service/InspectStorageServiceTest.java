package com.taskora.attachment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.application.port.in.InspectStorageUseCase.InspectedObject;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** SC-ATTACH-061 — service d'inspection à horloge fixe (ports simulés). */
class InspectStorageServiceTest {
  private static final Duration DEADLINE = Duration.ofMillis(2500);

  /** Horloge avancée par le stockage simulé. */
  private static final class MovingClock extends Clock {
    private Instant now = Instant.parse("2026-12-01T10:00:00Z");

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }

  private final MovingClock clock = new MovingClock();
  private final ObjectStoragePort storage = Mockito.mock(ObjectStoragePort.class);
  private final InspectStorageService service = new InspectStorageService(storage, clock, DEADLINE);

  private static List<String> keys(int n) {
    return IntStream.range(0, n)
        .mapToObj(i -> "2026/12/0123456789abcdef0123456789abcdef/f" + i + ".pdf")
        .toList();
  }

  private void each(Duration cost) {
    Mockito.when(storage.info(Mockito.any()))
        .thenAnswer(call -> {
          clock.now = clock.now.plus(cost);
          return Optional.empty();
        });
  }

  @Test
  @DisplayName("SC-ATTACH-061 une entrée par clé dans l'ordre ; hors motif vide sans appel")
  void entries() {
    String present = keys(1).getFirst();
    Mockito.when(storage.info(StorageKey.of(present)))
        .thenReturn(Optional.of(new ObjectInfo(12, "image/png")));
    Map<String, Optional<InspectedObject>> out = service.inspect(List.of("../x", present));
    assertThat(out.keySet()).containsExactly("../x", present);
    assertThat(out.get("../x")).isEmpty();
    assertThat(out.get(present)).contains(new InspectedObject("image/png", 12));
    Mockito.verify(storage).info(StorageKey.of(present));
    Mockito.verifyNoMoreInteractions(storage);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-061 échéance vérifiée avant chaque clé : au-delà de 2,5 s, erreur et plus d'appel")
  void deadline() {
    each(Duration.ofSeconds(1));
    assertThatThrownBy(() -> service.inspect(keys(5)))
        .isInstanceOf(RuntimeException.class)
        .isNotInstanceOf(UnsupportedOperationException.class);
    Mockito.verify(storage, Mockito.times(3)).info(Mockito.any());
  }

  @Test
  @DisplayName("SC-ATTACH-061 à 2,5 s exactement la clé suivante est encore interrogée")
  void atTheDeadline() {
    each(DEADLINE);
    assertThat(service.inspect(keys(2))).hasSize(2);
  }

  @Test
  @DisplayName("SC-ATTACH-061 une erreur du stockage se propage, jamais transformée en absent")
  void storageError() {
    Mockito.when(storage.info(Mockito.any()))
        .thenThrow(new StorageUnavailableException("info", 1, "AccessDenied", null));
    assertThatThrownBy(() -> service.inspect(keys(2)))
        .isInstanceOf(StorageUnavailableException.class);
  }
}
