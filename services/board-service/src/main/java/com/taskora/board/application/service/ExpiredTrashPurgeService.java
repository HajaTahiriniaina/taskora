package com.taskora.board.application.service;

import com.taskora.board.application.port.in.PurgeExpiredTrashUseCase;
import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import com.taskora.board.application.port.out.PurgeLockPort;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;

/** Passe de la purge planifiée (B-ADR-17 points 5 et 6). */
public class ExpiredTrashPurgeService implements PurgeExpiredTrashUseCase {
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

  @Override
  public TrashPurgePassReport runPass() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
