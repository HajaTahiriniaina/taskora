package com.taskora.attachment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StoredObject;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-ATTACH-070 — fichiers listés : clés conformes, plus vieilles que 7 jours, rien d'autre. */
class ListStoredFilesServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private static final Instant OLD = Instant.parse("2026-12-24T09:59:59Z");
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef.png";
  private static final String KEY_2 = "2026/12/0123456789abcdef0123456789abcdee/devis.pdf";

  private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
  private final List<String> out = new ArrayList<>();

  private ListStoredFilesService.Counts list(StoredObject... objects) {
    doAnswer(
            i -> {
              Consumer<StoredObject> consumer = i.getArgument(0);
              List.of(objects).forEach(consumer);
              return null;
            })
        .when(storage)
        .list(any());
    return new ListStoredFilesService(storage, Clock.fixed(NOW, ZoneOffset.UTC)).list(out::add);
  }

  @Test
  @DisplayName("SC-ATTACH-070 — clés conformes et anciennes : listées dans l'ordre, comptées")
  void listed() {
    ListStoredFilesService.Counts counts =
        list(new StoredObject(KEY, OLD), new StoredObject(KEY_2, OLD));
    assertThat(out).containsExactly(KEY, KEY_2);
    assertThat(counts).isEqualTo(new ListStoredFilesService.Counts(2, 0, 0));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 — brouillon : 7 jours pile, récent, daté du futur ou sans date → jamais listé")
  void recentProtected() {
    ListStoredFilesService.Counts counts =
        list(
            new StoredObject(KEY, NOW.minusSeconds(7 * 24 * 3600)),
            new StoredObject(KEY, NOW),
            new StoredObject(KEY, NOW.plusSeconds(60)),
            new StoredObject(KEY, null));
    assertThat(out).isEmpty();
    assertThat(counts).isEqualTo(new ListStoredFilesService.Counts(0, 4, 0));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 — objets d'une autre installation (sous son préfixe) ou étrangers : écartés par KeyPattern, comptés")
  void foreignIgnored() {
    ListStoredFilesService.Counts counts =
        list(
            new StoredObject("autre/" + KEY, OLD),
            new StoredObject("2026/" + KEY, OLD),
            new StoredObject("sauvegardes/taskora.sql.gz", OLD),
            new StoredObject(KEY + "\n" + KEY_2, OLD),
            new StoredObject(KEY + "\n", OLD),
            new StoredObject("/" + KEY, OLD),
            new StoredObject("", OLD));
    assertThat(out).isEmpty();
    assertThat(counts).isEqualTo(new ListStoredFilesService.Counts(0, 0, 7));
  }
}
