package com.taskora.board.domain.model;

import java.time.Duration;
import java.time.Instant;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Cadence de la purge planifiée (B-ADR-17 point 5), machine à états pure, horloge injectée : au
 * démarrage, prochaine passe = démarrage + {@code firstDelay} ; à chaque passage de l'état inactif
 * à l'état actif, prochaine passe = maintenant + {@code firstDelay} (le premier tic observé ne
 * compte pas comme un passage) ; ensuite toutes les {@code interval} ; à l'heure d'une passe, elle
 * est <b>toujours</b> jouée, état actif ou non (la passe journalise « sautée » si inactive) ; un
 * tic en retard ne rattrape jamais plusieurs passes.
 */
public final class PurgeCadence {
  private final Duration firstDelay;
  private final Duration interval;
  private Instant nextPass;
  private @Nullable Boolean previousActive;

  /**
   * Crée la cadence.
   *
   * @param startedAt démarrage
   * @param firstDelay délai avant la première passe (5 min)
   * @param interval délai entre deux passes (6 h)
   */
  public PurgeCadence(Instant startedAt, Duration firstDelay, Duration interval) {
    this.firstDelay = firstDelay;
    this.interval = interval;
    this.nextPass = startedAt.plus(firstDelay);
  }

  /**
   * Un tic.
   *
   * @param now instant du tic
   * @param active état effectif de la purge (autorisation locale et interrupteur)
   * @return vrai si une passe doit être jouée maintenant
   */
  public synchronized boolean tick(Instant now, boolean active) {
    @Nullable Boolean before = previousActive;
    previousActive = active;
    if (active && before != null && !before) {
      nextPass = now.plus(firstDelay);
      return false;
    }
    if (now.isBefore(nextPass)) {
      return false;
    }
    nextPass = now.plus(interval);
    return true;
  }

  /**
   * Instant de la prochaine passe.
   *
   * @return instant
   */
  public synchronized Instant nextPassAt() {
    return nextPass;
  }
}
