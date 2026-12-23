package com.taskora.gateway.domain.loginlimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Compteurs d'échecs de connexion (E9, G-ADR-14) : fenêtre glissante, par e-mail et par adresse IP,
 * en mémoire et bornés. Au-delà de la borne, le compteur le moins récemment sollicité est évincé.
 */
public final class LoginLimiter {

  /**
   * Seuils.
   *
   * @param maxFailuresPerEmail échecs tolérés par e-mail dans la fenêtre
   * @param maxFailuresPerIp échecs tolérés par IP, {@code 0} = compteur coupé
   * @param window durée de la fenêtre glissante
   * @param maxCounters nombre maximal de compteurs gardés
   */
  public record Settings(
      int maxFailuresPerEmail, int maxFailuresPerIp, Duration window, int maxCounters) {}

  /** Réponse à une demande de place. */
  public sealed interface Decision {

    /**
     * La tentative peut atteindre identity.
     *
     * @param attempt place occupée, à rendre par une seule de ses méthodes
     */
    record Allowed(Attempt attempt) implements Decision {}

    /**
     * La limite est atteinte.
     *
     * @param retryAfter délai avant la prochaine tentative possible, positif
     */
    record Refused(Duration retryAfter) implements Decision {}
  }

  /** Tentative en cours : elle occupe une place jusqu'à son issue. */
  public interface Attempt {

    /** Identity a répondu 401 : l'échec est compté. */
    void failed();

    /** Connexion réussie : le compteur de l'e-mail est vidé, la place est rendue. */
    void succeeded();

    /** Toute autre issue : la place est rendue sans rien compter. */
    void released();
  }

  private static final Duration MIN_RETRY = Duration.ofSeconds(1);
  private static final int INITIAL_CAPACITY = 16;
  private static final float LOAD_FACTOR = 0.75F;

  private final Clock clock;
  private final Settings settings;
  private final Map<String, Counter> counters;

  /**
   * Crée le compteur.
   *
   * @param clock horloge
   * @param settings seuils
   */
  public LoginLimiter(Clock clock, Settings settings) {
    this.clock = clock;
    this.settings = settings;
    this.counters =
        new LinkedHashMap<>(INITIAL_CAPACITY, LOAD_FACTOR, true) {
          private static final long serialVersionUID = 1L;

          @Override
          protected boolean removeEldestEntry(Map.Entry<String, Counter> eldest) {
            return size() > settings.maxCounters();
          }
        };
  }

  /**
   * Demande une place.
   *
   * @param email e-mail tel que reçu, ou null si le corps est illisible
   * @param ip adresse du client vue par nginx
   * @return la décision
   */
  public synchronized Decision tryAcquire(@Nullable String email, String ip) {
    Instant now = clock.instant();
    List<Slot> slots = new ArrayList<>(2);
    if (email != null) {
      slots.add(new Slot("e:" + LoginKeys.emailKey(email), settings.maxFailuresPerEmail(), true));
    }
    if (settings.maxFailuresPerIp() > 0) {
      slots.add(new Slot("i:" + LoginKeys.ipKey(ip), settings.maxFailuresPerIp(), false));
    }

    Duration retryAfter = Duration.ZERO;
    for (Slot slot : slots) {
      Duration wait = waitFor(counters.get(slot.key()), slot.limit(), now);
      retryAfter = wait.compareTo(retryAfter) > 0 ? wait : retryAfter;
    }
    if (retryAfter.isPositive()) {
      return new Decision.Refused(retryAfter);
    }

    List<Held> held = new ArrayList<>(slots.size());
    for (Slot slot : slots) {
      Counter counter = counters.computeIfAbsent(slot.key(), key -> new Counter());
      counter.pending++;
      held.add(new Held(slot, counter));
    }
    return new Decision.Allowed(new Pending(held));
  }

  /** Vide tous les compteurs (limite coupée). */
  public synchronized void clear() {
    counters.clear();
  }

  /**
   * Nombre de compteurs en mémoire.
   *
   * @return compteurs d'e-mails et d'IP confondus
   */
  public synchronized int counters() {
    return counters.size();
  }

  /** Attente imposée par un compteur, nulle s'il reste une place. */
  private Duration waitFor(@Nullable Counter counter, int limit, Instant now) {
    if (counter == null) {
      return Duration.ZERO;
    }
    counter.expire(now.minus(settings.window()));
    if (counter.failures.size() + counter.pending < limit) {
      return Duration.ZERO;
    }
    // Les places tenues par des tentatives en cours se libèrent sans délai connu.
    Instant oldest = counter.failures.peekFirst();
    if (oldest == null || counter.failures.size() < limit) {
      return MIN_RETRY;
    }
    Duration wait = Duration.between(now, oldest.plus(settings.window()));
    return wait.compareTo(MIN_RETRY) > 0 ? wait : MIN_RETRY;
  }

  /** Échecs datés et tentatives en cours d'une clé. */
  private static final class Counter {
    private final Deque<Instant> failures = new ArrayDeque<>();
    private int pending;

    private void expire(Instant limit) {
      Instant oldest = failures.peekFirst();
      while (oldest != null && !oldest.isAfter(limit)) {
        failures.removeFirst();
        oldest = failures.peekFirst();
      }
    }
  }

  private record Slot(String key, int limit, boolean email) {}

  private record Held(Slot slot, Counter counter) {}

  /** Issue d'une tentative : seule la première compte. */
  private enum Outcome {
    FAILED,
    SUCCEEDED,
    RELEASED
  }

  private final class Pending implements Attempt {
    private final List<Held> held;
    private boolean settled;

    private Pending(List<Held> held) {
      this.held = held;
    }

    @Override
    public void failed() {
      settle(Outcome.FAILED);
    }

    @Override
    public void succeeded() {
      settle(Outcome.SUCCEEDED);
    }

    @Override
    public void released() {
      settle(Outcome.RELEASED);
    }

    private void settle(Outcome outcome) {
      synchronized (LoginLimiter.this) {
        if (settled) {
          return;
        }
        settled = true;
        Instant now = clock.instant();
        for (Held place : held) {
          Counter counter = place.counter();
          counter.pending--;
          if (outcome == Outcome.FAILED) {
            counter.failures.addLast(now);
          } else if (outcome == Outcome.SUCCEEDED && place.slot().email()) {
            counter.failures.clear();
          }
          if (counter.pending == 0 && counter.failures.isEmpty()) {
            counters.remove(place.slot().key(), counter);
          }
        }
      }
    }
  }
}
