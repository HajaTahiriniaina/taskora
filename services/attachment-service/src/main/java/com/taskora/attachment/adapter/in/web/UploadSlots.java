package com.taskora.attachment.adapter.in.web;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Limiteur de téléversements simultanés (A-ATT-20 point 4, DV-17) : la place est prise après la
 * méthode, le jeton, l'identifiant et l'accès, juste avant la lecture du corps, et rendue à la
 * fermeture du {@link Slot} (succès, refus, panne, coupure).
 */
public final class UploadSlots {
  private final Semaphore slots;
  private final Duration maxWait;

  /**
   * Crée le limiteur.
   *
   * @param slots nombre de places
   * @param maxWait attente maximale d'une place
   */
  public UploadSlots(int slots, Duration maxWait) {
    this.slots = new Semaphore(slots, true);
    this.maxWait = maxWait;
  }

  Slot open() {
    return new Slot();
  }

  /** Place d'une requête, à ouvrir en try-with-resources ; rien n'est pris avant {@link #take}. */
  final class Slot implements AutoCloseable {
    private boolean held;

    private Slot() {}

    /**
     * Attend une place.
     *
     * @throws Unavailable aucune place dans le délai, ou attente interrompue
     */
    void take() {
      try {
        held = slots.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      if (!held) {
        throw new Unavailable();
      }
    }

    @Override
    public void close() {
      if (held) {
        held = false;
        slots.release();
      }
    }
  }

  /** Aucune place de téléversement : 503. */
  static final class Unavailable extends RuntimeException {
    @java.io.Serial private static final long serialVersionUID = 1L;
  }
}
