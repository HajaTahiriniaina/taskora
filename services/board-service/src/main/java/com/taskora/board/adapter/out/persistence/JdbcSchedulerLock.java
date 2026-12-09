package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.PurgeLockPort;

/**
 * Verrou d'instance {@code board.scheduler_lock} (nom {@code trash-purge}) et, par {@link
 * MariaDbNamedLock}, verrou nommé commun (squelette).
 */
public class JdbcSchedulerLock implements PurgeLockPort {

  @Override
  public boolean tryAcquireInstance() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public boolean tryAcquireGlobal() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public boolean stillHeld() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void release() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
