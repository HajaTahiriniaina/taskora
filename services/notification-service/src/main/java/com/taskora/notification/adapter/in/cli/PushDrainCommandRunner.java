package com.taskora.notification.adapter.in.cli;

import com.taskora.notification.application.port.in.AdministerPushQueueUseCase;
import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import java.io.PrintStream;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Commande {@code --notification.push-drain=send|abandon} (N-ADR-13 point 9). Codes : 0 file vide,
 * 2 il reste des lignes, 1 erreur. La sortie ne contient que des nombres.
 */
public final class PushDrainCommandRunner {
  /** Préfixe de l'argument de mode. */
  public static final String MODE_ARG = "--notification.push-drain=";

  /** Préfixe de l'argument d'attente maximale du mode {@code send}. */
  public static final String TIMEOUT_ARG = "--notification.push-drain.timeout=";

  private static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(2);
  private static final Duration LEASE = Duration.ofSeconds(30);
  private static final Duration PAUSE = Duration.ofSeconds(1);

  /**
   * Demande analysée de la ligne de commande.
   *
   * @param abandon vrai pour {@code abandon}, faux pour {@code send}
   * @param timeout attente maximale de {@code send}
   */
  public record Request(boolean abandon, Duration timeout) {}

  private final DeliverPendingPushUseCase relay;
  private final AdministerPushQueueUseCase queue;
  private final PrintStream out;

  /**
   * Crée la commande.
   *
   * @param relay passage du relais
   * @param queue état de la file
   * @param out sortie standard
   */
  public PushDrainCommandRunner(
      DeliverPendingPushUseCase relay, AdministerPushQueueUseCase queue, PrintStream out) {
    this.relay = relay;
    this.queue = queue;
    this.out = out;
  }

  /**
   * Indique si la commande est demandée.
   *
   * @param args arguments de {@code main}
   * @return vrai si {@link #MODE_ARG} est présent
   */
  public static boolean requested(String... args) {
    for (String arg : args) {
      if (arg.startsWith(MODE_ARG)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Analyse la ligne de commande.
   *
   * @param args arguments de {@code main}
   * @return demande, ou {@code null} si le mode ou l'attente sont invalides
   */
  public static @Nullable Request parse(String... args) {
    String mode = null;
    Duration timeout = DEFAULT_TIMEOUT;
    for (String arg : args) {
      if (arg.startsWith(MODE_ARG)) {
        mode = arg.substring(MODE_ARG.length());
      } else if (arg.startsWith(TIMEOUT_ARG)) {
        try {
          timeout = Duration.parse(arg.substring(TIMEOUT_ARG.length()));
        } catch (DateTimeParseException e) {
          return null;
        }
      }
    }
    if (timeout.isNegative() || !("send".equals(mode) || "abandon".equals(mode))) {
      return null;
    }
    return new Request("abandon".equals(mode), timeout);
  }

  /**
   * Exécute la commande.
   *
   * @param request demande analysée
   * @return code de sortie (0, 1 ou 2)
   */
  public int run(Request request) {
    try {
      return request.abandon() ? abandon() : send(request.timeout());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return 1;
    } catch (RuntimeException e) {
      out.println(
          "notification.push-drain : erreur technique (" + e.getClass().getSimpleName() + ")");
      return 1;
    }
  }

  private int send(Duration timeout) throws InterruptedException {
    long start = System.nanoTime();
    long processed = 0;
    while (true) {
      int claimed = relay.deliverDue();
      processed += claimed;
      long left = queue.countPending();
      Duration remaining = timeout.minusNanos(System.nanoTime() - start);
      if (left == 0 || !remaining.isPositive()) {
        out.println("push-drain.traitees=" + processed);
        out.println("push-drain.restantes=" + left);
        return left == 0 ? 0 : 2;
      }
      if (claimed == 0) {
        Thread.sleep(remaining.compareTo(PAUSE) < 0 ? remaining : PAUSE);
      }
    }
  }

  /** Attend la fin des baux en cours (le relais est arrêté), puis abandonne tout. */
  private int abandon() throws InterruptedException {
    queue.countPending(); // base injoignable : échec avant l'attente
    Thread.sleep(LEASE);
    int abandoned = queue.abandonPending();
    long left = queue.countPending();
    out.println("push-drain.abandonnees=" + abandoned);
    out.println("push-drain.restantes=" + left);
    return left == 0 ? 0 : 2;
  }
}
