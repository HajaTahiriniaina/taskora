package com.taskora.notification.application.port.out;

/** Réveil du relais après validation ; seule jonction entre les lots A et B. */
public interface PushWakeUpPort {
  /** Ne bloque pas et ne lève rien. */
  void wakeUp();
}
