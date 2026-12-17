package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.LegacyClockPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** Copie identique de celle d'attachment-service (I-ADR-5). Squelette. */
public class LegacyClock implements LegacyClockPort {
  /**
   * Crée l'horloge.
   *
   * @param clock horloge injectée
   * @param zone fuseau historique
   */
  public LegacyClock(Clock clock, ZoneId zone) {}

  @Override
  public LocalDateTime nowWall() {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  @Override
  public Instant now() {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  @Override
  public LocalDateTime toWall(Instant instant) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  @Override
  public OffsetDateTime fromWall(LocalDateTime wall) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  @Override
  public Instant instantOf(LocalDateTime wall) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
