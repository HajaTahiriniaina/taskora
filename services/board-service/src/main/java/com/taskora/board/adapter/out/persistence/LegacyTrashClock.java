package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.TrashClockPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;

/** Horloge de la purge sur {@link LegacyClock} (B-ADR-11, B-ADR-17 point 5) : squelette. */
public class LegacyTrashClock implements TrashClockPort {
  private final LegacyClock legacy;
  private final Clock clock;

  /**
   * Crée l'horloge.
   *
   * @param legacy conversions heure murale de Paris
   * @param clock horloge injectée
   */
  public LegacyTrashClock(LegacyClock legacy, Clock clock) {
    this.legacy = legacy;
    this.clock = clock;
  }

  @Override
  public Instant now() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public LocalDateTime purgeBound() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
