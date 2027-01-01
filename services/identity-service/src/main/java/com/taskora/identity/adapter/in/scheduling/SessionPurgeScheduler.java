package com.taskora.identity.adapter.in.scheduling;

import com.taskora.identity.application.port.in.PurgeSessionsUseCase;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Purge des sessions mobiles finies depuis plus de 30 jours : toutes les heures, par lots, sous le
 * même genre de verrou que l'outbox (FOR UPDATE SKIP LOCKED). Désactivable par
 * identity.session-purge.enabled (le bean n'est alors pas créé), et toujours en mode commande.
 */
public class SessionPurgeScheduler {
  static final int BATCH_SIZE = 500;
  private static final Logger LOG = LoggerFactory.getLogger(SessionPurgeScheduler.class);

  private final PurgeSessionsUseCase sessions;

  public SessionPurgeScheduler(PurgeSessionsUseCase sessions) {
    this.sessions = sessions;
  }

  @Scheduled(fixedDelay = 60, initialDelay = 5, timeUnit = TimeUnit.MINUTES)
  public void purge() {
    try {
      int purged;
      do {
        purged = sessions.purge(BATCH_SIZE);
      } while (purged == BATCH_SIZE);
    } catch (RuntimeException e) {
      // Base indisponible, etc. : nouvel essai au prochain passage.
      LOG.warn("Purge des sessions en échec : {}", e.getClass().getSimpleName());
    }
  }
}
