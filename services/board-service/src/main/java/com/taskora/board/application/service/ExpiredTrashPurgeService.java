package com.taskora.board.application.service;

import com.taskora.board.application.port.in.PurgeExpiredTrashUseCase;
import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.application.port.in.TrashPurgePassReport.Outcome;
import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import com.taskora.board.application.port.out.PurgeLockPort;
import com.taskora.board.application.port.out.PurgeSwitchState;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Passe de la purge planifiée (B-ADR-17 points 5 et 6) : état effectif relu, verrou d'instance puis
 * verrou nommé commun, interrupteur relu après les verrous, tableaux, puis listes, puis cartes
 * échus par lots de 100 (pagination par identifiant), une transaction par élément (le cœur {@link
 * TrashPurger}). Une ligne de journal par passe, en nombres et mots-clés seulement.
 */
public class ExpiredTrashPurgeService implements PurgeExpiredTrashUseCase {
  /** Taille d'un lot de sélection (H1-T5). */
  static final int BATCH = 100;

  private static final System.Logger LOG = System.getLogger("com.taskora.board.purge");

  private final boolean enabled;
  private final TrashPurgeSwitchPort purgeSwitch;
  private final PurgeLockPort locks;
  private final ExpiredTrashQueryPort expired;
  private final TrashPurger purger;
  private final TrashClockPort clock;

  /**
   * Assemble le service.
   *
   * @param enabled autorisation locale ({@code BOARD_PURGE_ENABLED})
   * @param purgeSwitch interrupteur persistant
   * @param locks verrous d'instance et nommé
   * @param expired sélection des éléments échus
   * @param purger cœur partagé
   * @param clock horloge de la purge
   */
  public ExpiredTrashPurgeService(
      boolean enabled,
      TrashPurgeSwitchPort purgeSwitch,
      PurgeLockPort locks,
      ExpiredTrashQueryPort expired,
      TrashPurger purger,
      TrashClockPort clock) {
    this.enabled = enabled;
    this.purgeSwitch = purgeSwitch;
    this.locks = locks;
    this.expired = expired;
    this.purger = purger;
    this.clock = clock;
  }

  /** Compteurs d'une passe en cours. */
  private static final class Counters {
    private int boards;
    private int lists;
    private int cards;
    private int keys;
    private int messages;
    private int failed;
    private boolean interrupted;

    void add(PurgeTarget target, TrashPurger.Purged purged) {
      if (target == PurgeTarget.BOARD) {
        boards++;
      } else if (target == PurgeTarget.LIST) {
        lists++;
      } else {
        cards++;
      }
      keys += purged.keys();
      messages += purged.messages();
    }
  }

  @Override
  public TrashPurgePassReport runPass() {
    Instant started = clock.now();
    PurgeSwitchState first = purgeSwitch.read();
    if (!enabled) {
      return skipped("disabled", first, started);
    }
    if (first != PurgeSwitchState.BOARD) {
      return skipped(offReason(first), first, started);
    }
    Counters counters = new Counters();
    try {
      return playPass(started, counters);
    } catch (RuntimeException e) {
      return failed(e, started, counters);
    } finally {
      releaseQuietly();
    }
  }

  private TrashPurgePassReport playPass(Instant started, Counters counters) {
    if (!locks.tryAcquireInstance()) {
      return skipped("instance-lock", PurgeSwitchState.BOARD, started);
    }
    if (!locks.tryAcquireGlobal()) {
      return skipped("global-lock", PurgeSwitchState.BOARD, started);
    }
    PurgeSwitchState again = purgeSwitch.read();
    if (again != PurgeSwitchState.BOARD) {
      return skipped(offReason(again), again, started);
    }
    LocalDateTime bound = clock.purgeBound();
    runTarget(PurgeTarget.BOARD, bound, counters);
    if (!counters.interrupted) {
      runTarget(PurgeTarget.LIST, bound, counters);
    }
    if (!counters.interrupted) {
      runTarget(PurgeTarget.CARD, bound, counters);
    }
    TrashPurgePassReport report =
        new TrashPurgePassReport(
            Outcome.EXECUTED,
            "",
            counters.boards,
            counters.lists,
            counters.cards,
            counters.keys,
            counters.messages,
            counters.failed,
            counters.interrupted,
            elapsed(started));
    LOG.log(
        System.Logger.Level.INFO,
        "trash-purge pass side=board outcome=executed boards="
            + report.boards()
            + " lists="
            + report.lists()
            + " cards="
            + report.cards()
            + " keys="
            + report.keys()
            + " messages="
            + report.messages()
            + " failed="
            + report.failedItems()
            + " interrupted="
            + (report.interrupted() ? "yes" : "no")
            + " durationMs="
            + report.duration().toMillis());
    return report;
  }

  /** Purge les éléments échus d'une nature, par lots de {@link #BATCH} par identifiant. */
  private void runTarget(PurgeTarget target, LocalDateTime bound, Counters counters) {
    int after = 0;
    while (true) {
      List<Integer> ids = select(target, bound, after);
      for (int id : ids) {
        if (!stillAllowed()) {
          counters.interrupted = true;
          return;
        }
        purgeOne(target, id, bound, counters);
        after = id;
      }
      if (ids.size() < BATCH) {
        return;
      }
    }
  }

  private List<Integer> select(PurgeTarget target, LocalDateTime bound, int after) {
    return switch (target) {
      case BOARD -> expired.expiredBoards(bound, after, BATCH);
      case LIST -> expired.expiredLists(bound, after, BATCH);
      case CARD -> expired.expiredCards(bound, after, BATCH);
    };
  }

  private void purgeOne(PurgeTarget target, int id, LocalDateTime bound, Counters counters) {
    try {
      Optional<TrashPurger.Purged> purged =
          purger.purge(target, id, PurgeMode.SCHEDULE, PurgeTrigger.SCHEDULE, null, bound);
      purged.ifPresent(p -> counters.add(target, p));
    } catch (RuntimeException e) {
      counters.failed++;
      LOG.log(
          System.Logger.Level.WARNING,
          "trash-purge item failed target="
              + target.name().toLowerCase(Locale.ROOT)
              + " id="
              + id
              + " error="
              + e.getClass().getSimpleName());
    }
  }

  /** L'interrupteur désigne toujours board-service et les verrous sont toujours détenus. */
  private boolean stillAllowed() {
    return purgeSwitch.read() == PurgeSwitchState.BOARD && locks.stillHeld();
  }

  private void releaseQuietly() {
    try {
      locks.release();
    } catch (RuntimeException e) {
      LOG.log(
          System.Logger.Level.WARNING,
          "trash-purge lock release failed error=" + e.getClass().getSimpleName());
    }
  }

  private TrashPurgePassReport skipped(String reason, PurgeSwitchState owner, Instant started) {
    LOG.log(
        System.Logger.Level.INFO,
        "trash-purge pass side=board outcome=skipped reason=" + reason + " owner=" + owner.token());
    return new TrashPurgePassReport(
        Outcome.SKIPPED, reason, 0, 0, 0, 0, 0, 0, false, elapsed(started));
  }

  private TrashPurgePassReport failed(RuntimeException e, Instant started, Counters counters) {
    LOG.log(
        System.Logger.Level.WARNING,
        "trash-purge pass side=board outcome=failed error=" + e.getClass().getSimpleName());
    return new TrashPurgePassReport(
        Outcome.FAILED,
        "",
        counters.boards,
        counters.lists,
        counters.cards,
        counters.keys,
        counters.messages,
        counters.failed,
        counters.interrupted,
        elapsed(started));
  }

  private Duration elapsed(Instant started) {
    return Duration.between(started, clock.now());
  }

  private static String offReason(PurgeSwitchState state) {
    return state == PurgeSwitchState.UNREADABLE ? "switch-unreadable" : "switch-off";
  }
}
