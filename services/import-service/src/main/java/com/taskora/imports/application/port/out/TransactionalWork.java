package com.taskora.imports.application.port.out;

/** Travail exécuté dans une transaction. */
@FunctionalInterface
public interface TransactionalWork {
  /** Exécute le travail. */
  void run();
}
