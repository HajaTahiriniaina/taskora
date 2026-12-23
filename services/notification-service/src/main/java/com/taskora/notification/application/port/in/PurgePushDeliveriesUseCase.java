package com.taskora.notification.application.port.in;

/** T3 : purge des lignes DONE et FAILED de plus de 7 jours, sous verrou (N-ADR-6 point 6). */
public interface PurgePushDeliveriesUseCase {
  /** Nombre de lignes supprimées ; 0 si le verrou est tenu par une autre instance. */
  int purge();
}
