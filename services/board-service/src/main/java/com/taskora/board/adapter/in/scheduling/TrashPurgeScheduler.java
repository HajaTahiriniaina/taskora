package com.taskora.board.adapter.in.scheduling;

import com.taskora.board.application.port.in.PurgeExpiredTrashUseCase;
import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.application.port.out.PurgeSwitchState;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import com.taskora.board.domain.model.PurgeCadence;
import java.time.Clock;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Planificateur de la purge (B-ADR-9 révisée, B-ADR-17 point 5) : un tic toutes les {@code
 * board.purge.tick} lit l'état effectif, délègue à {@link PurgeCadence} puis à {@link
 * PurgeExpiredTrashUseCase}. {@link #tick()} est public : les tests le déclenchent à la main avec
 * l'horloge injectée.
 *
 * <p>L'état effectif est « autorisation locale ({@code board.purge.enabled}) et interrupteur sur
 * {@code board} ». Il est relu à chaque tic ; son premier relevé et chacun de ses changements sont
 * journalisés. À l'heure d'une passe, elle est toujours jouée : inactive, elle journalise « sautée
 * ».
 */
public class TrashPurgeScheduler {
  private static final Logger LOG = LoggerFactory.getLogger("com.taskora.board.purge");

  private final PurgeExpiredTrashUseCase purge;
  private final TrashPurgeSwitchPort purgeSwitch;
  private final PurgeCadence cadence;
  private final Clock clock;
  private final boolean enabled;
  private @Nullable String lastState;
  private volatile boolean active;

  /**
   * Assemble le planificateur.
   *
   * @param purge passe de purge
   * @param purgeSwitch interrupteur persistant
   * @param cadence cadence (démarrage, premier délai, intervalle)
   * @param clock horloge injectée
   * @param enabled autorisation locale ({@code board.purge.enabled})
   */
  public TrashPurgeScheduler(
      PurgeExpiredTrashUseCase purge,
      TrashPurgeSwitchPort purgeSwitch,
      PurgeCadence cadence,
      Clock clock,
      boolean enabled) {
    this.purge = purge;
    this.purgeSwitch = purgeSwitch;
    this.cadence = cadence;
    this.clock = clock;
    this.enabled = enabled;
  }

  /**
   * Tic planifié ({@code board.purge.tick}, 1 min par défaut) : jamais d'exception vers le
   * planificateur de Spring.
   */
  @Scheduled(
      fixedDelayString = "${board.purge.tick:PT1M}",
      initialDelayString = "${board.purge.tick:PT1M}")
  public void scheduledTick() {
    try {
      tick();
    } catch (RuntimeException e) {
      LOG.warn("trash-purge tick failed error={}", e.getClass().getSimpleName());
    }
  }

  /**
   * Un tic.
   *
   * @return le rapport de la passe jouée, ou vide si aucune passe n'était due
   */
  public synchronized Optional<TrashPurgePassReport> tick() {
    PurgeSwitchState owner = purgeSwitch.read();
    boolean nowActive = enabled && owner == PurgeSwitchState.BOARD;
    active = nowActive;
    logState(owner, nowActive);
    if (!cadence.tick(clock.instant(), nowActive)) {
      return Optional.empty();
    }
    return Optional.of(purge.runPass());
  }

  /**
   * Dernier état effectif relevé (métrique {@code board_trash_purge_active}).
   *
   * @return vrai si la purge est active
   */
  public boolean isActive() {
    return active;
  }

  private void logState(PurgeSwitchState owner, boolean nowActive) {
    String state =
        "enabled="
            + (enabled ? "on" : "off")
            + " owner="
            + owner.token()
            + " active="
            + (nowActive ? "yes" : "no");
    if (!state.equals(lastState)) {
      lastState = state;
      LOG.info("trash-purge switch side=board {}", state);
    }
  }
}
