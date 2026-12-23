package com.taskora.imports.support;

import java.io.Serial;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Objet d'export qui interrompt l'analyse passée l'échéance : chaque lecture la contrôle, dans le
 * fil du test. Une analyse trop longue échoue au lieu de continuer dans un fil abandonné.
 */
public final class DeadlineMap extends LinkedHashMap<String, Object> {
  @Serial private static final long serialVersionUID = 1L;

  private final transient Deadline deadline;

  private DeadlineMap(Map<String, Object> source, Deadline deadline) {
    super(source);
    this.deadline = deadline;
  }

  @Override
  public @Nullable Object get(@Nullable Object key) {
    deadline.check();
    return super.get(key);
  }

  /** Échéance commune aux objets d'un export ; sans effet avant {@link #start}. */
  public static final class Deadline {
    private long end;
    private @Nullable Duration limit;

    public DeadlineMap guard(Map<String, Object> source) {
      return new DeadlineMap(source, this);
    }

    public void start(Duration duration) {
      limit = duration;
      end = System.nanoTime() + duration.toNanos();
    }

    private void check() {
      if (limit != null && System.nanoTime() - end > 0) {
        throw new AssertionError("Analyse non terminée en " + limit.toSeconds() + " s.");
      }
    }
  }
}
