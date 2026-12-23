package com.taskora.gateway.domain.loginlimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * Compteurs d'échecs de connexion (E9, G-ADR-14) : fenêtre glissante, par e-mail et par adresse IP,
 * en mémoire et bornés. Au-delà de la borne, le compteur sous le seuil le moins récemment sollicité
 * est évincé. Un compteur au seuil ne l'est jamais : s'ils le sont tous, toute tentative qui en
 * demanderait un nouveau est refusée jusqu'à la première expiration.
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

    /**
     * Connexion réussie : la place est rendue et le compteur de l'e-mail est vidé, sauf le compteur
     * commun des e-mails hors ASCII imprimable.
     */
    void succeeded();

    /** Toute autre issue : la place est rendue sans rien compter. */
    void released();
  }

  private static final Duration MIN_RETRY = Duration.ofSeconds(1);

  private final Clock clock;
  private final Settings settings;
  private final Map<String, Counter> counters = new HashMap<>();

  /** Compteurs sous le seuil, seuls évinçables, du moins au plus récemment sollicité. */
  private final LinkedHashSet<Counter> evictable = new LinkedHashSet<>();

  /** Compteurs au seuil portant des échecs, par date d'expiration. */
  private final NavigableSet<Counter> blocked =
      new TreeSet<>(
          Comparator.comparing(LoginLimiter.Counter::oldest)
              .thenComparingLong(counter -> counter.id));

  private long created;

  /**
   * Crée le compteur.
   *
   * @param clock horloge
   * @param settings seuils
   */
  public LoginLimiter(Clock clock, Settings settings) {
    this.clock = clock;
    this.settings = settings;
  }

  /**
   * Demande une place.
   *
   * @param email e-mail tel que reçu, ou null si le corps est illisible
   * @param ip adresse du client vue par nginx
   * @return la décision
   */
  public Decision tryAcquire(@Nullable String email, String ip) {
    // Les clés sont calculées hors verrou : leur coût croît avec la taille de l'entrée.
    List<Slot> slots = new ArrayList<>(2);
    if (email != null) {
      String key = LoginKeys.emailKey(email);
      slots.add(new Slot("e:" + key, settings.maxFailuresPerEmail(), !LoginKeys.isCommonKey(key)));
    }
    if (settings.maxFailuresPerIp() > 0) {
      slots.add(new Slot("i:" + LoginKeys.ipKey(ip), settings.maxFailuresPerIp(), false));
    }
    return acquire(slots);
  }

  /** Vide tous les compteurs (limite coupée). */
  public synchronized void clear() {
    counters.clear();
    evictable.clear();
    blocked.clear();
  }

  /**
   * Nombre de compteurs en mémoire.
   *
   * @return compteurs d'e-mails et d'IP confondus
   */
  public synchronized int counters() {
    return counters.size();
  }

  private synchronized Decision acquire(List<Slot> slots) {
    Instant now = clock.instant();
    releaseExpired(now);

    // Détachés le temps de la décision : aucun ne peut être évincé au profit d'un autre.
    Duration retryAfter = Duration.ZERO;
    int missing = 0;
    List<Counter> present = new ArrayList<>(slots.size());
    for (Slot slot : slots) {
      Counter counter = counters.get(slot.key());
      if (counter == null) {
        missing++;
        continue;
      }
      detach(counter);
      counter.expire(now.minus(settings.window()));
      present.add(counter);
      Duration wait = waitFor(counter, now);
      retryAfter = wait.compareTo(retryAfter) > 0 ? wait : retryAfter;
    }
    int excess = counters.size() + missing - settings.maxCounters();
    if (!retryAfter.isPositive() && excess > evictable.size()) {
      retryAfter = untilFirstExpiry(now);
    }
    if (retryAfter.isPositive()) {
      present.forEach(this::attach);
      return new Decision.Refused(retryAfter);
    }

    for (int i = 0; i < excess; i++) {
      Counter eldest = evictable.removeFirst();
      counters.remove(eldest.key);
    }
    List<Held> held = new ArrayList<>(slots.size());
    for (Slot slot : slots) {
      Counter counter =
          counters.computeIfAbsent(slot.key(), key -> new Counter(key, slot.limit(), created++));
      detach(counter);
      counter.pending++;
      attach(counter);
      held.add(new Held(slot, counter));
    }
    return new Decision.Allowed(new Pending(held));
  }

  /** Les compteurs repassés sous le seuil par le temps redeviennent évinçables. */
  private void releaseExpired(Instant now) {
    Instant limit = now.minus(settings.window());
    while (!blocked.isEmpty() && !blocked.getFirst().oldest().isAfter(limit)) {
      Counter counter = blocked.removeFirst();
      counter.expire(limit);
      attach(counter);
    }
  }

  private void detach(Counter counter) {
    // Avant toute modification : l'ordre des bloqués dépend des échecs.
    evictable.remove(counter);
    if (!counter.failures.isEmpty()) {
      blocked.remove(counter);
    }
  }

  /** Range un compteur détaché selon son état ; vide, il est supprimé. */
  private void attach(Counter counter) {
    if (counter.pending == 0 && counter.failures.isEmpty()) {
      counters.remove(counter.key, counter);
    } else if (!counter.full()) {
      evictable.add(counter);
    } else if (!counter.failures.isEmpty()) {
      blocked.add(counter);
    }
  }

  /** Attente imposée par un compteur, nulle s'il reste une place. */
  private Duration waitFor(Counter counter, Instant now) {
    if (!counter.full()) {
      return Duration.ZERO;
    }
    // Les places tenues par des tentatives en cours se libèrent sans délai connu.
    if (counter.failures.size() < counter.limit) {
      return MIN_RETRY;
    }
    return until(counter.oldest(), now);
  }

  private Duration untilFirstExpiry(Instant now) {
    return blocked.isEmpty() ? MIN_RETRY : until(blocked.getFirst().oldest(), now);
  }

  private Duration until(Instant failure, Instant now) {
    Duration wait = Duration.between(now, failure.plus(settings.window()));
    return wait.compareTo(MIN_RETRY) > 0 ? wait : MIN_RETRY;
  }

  /** Échecs datés et tentatives en cours d'une clé. */
  private static final class Counter {
    private final String key;
    private final int limit;
    private final long id;
    private final Deque<Instant> failures = new ArrayDeque<>();
    private int pending;

    private Counter(String key, int limit, long id) {
      this.key = key;
      this.limit = limit;
      this.id = id;
    }

    private boolean full() {
      return failures.size() + pending >= limit;
    }

    private Instant oldest() {
      return failures.getFirst();
    }

    private void expire(Instant limit) {
      Instant oldest = failures.peekFirst();
      while (oldest != null && !oldest.isAfter(limit)) {
        failures.removeFirst();
        oldest = failures.peekFirst();
      }
    }
  }

  private record Slot(String key, int limit, boolean emptiedBySuccess) {}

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
          // Évincé ou vidé entre-temps : son issue n'a plus où se compter.
          if (counters.get(counter.key) != counter) {
            continue;
          }
          detach(counter);
          counter.pending--;
          if (outcome == Outcome.FAILED) {
            counter.failures.addLast(now);
          } else if (outcome == Outcome.SUCCEEDED && place.slot().emptiedBySuccess()) {
            counter.failures.clear();
          }
          attach(counter);
        }
      }
    }
  }
}
