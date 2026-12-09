package com.taskora.board.adapter.in.scheduling;

import com.taskora.board.application.port.in.PurgeExpiredTrashUseCase;
import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import com.taskora.board.domain.model.PurgeCadence;
import java.time.Clock;
import java.util.Optional;

/**
 * Planificateur de la purge (B-ADR-9 révisée, B-ADR-17 point 5) : un tic toutes les {@code
 * board.purge.tick} lit l'état effectif, délègue à {@link PurgeCadence} puis à {@link
 * PurgeExpiredTrashUseCase}. {@link #tick()} est public : les tests le déclenchent à la main avec
 * l'horloge injectée.
 */
public class TrashPurgeScheduler {
  private final PurgeExpiredTrashUseCase purge;
  private final TrashPurgeSwitchPort purgeSwitch;
  private final PurgeCadence cadence;
  private final Clock clock;
  private final boolean enabled;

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
   * Un tic.
   *
   * @return le rapport de la passe jouée, ou vide si aucune passe n'était due
   */
  public Optional<TrashPurgePassReport> tick() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
