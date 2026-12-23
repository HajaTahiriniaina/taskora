package com.taskora.gateway.support;

/**
 * Garde-fou : la pile de production est publiée sur la machine qui exécute les tests (8080 à 8088).
 * Aucun test ne doit lui parler.
 */
public final class TestPorts {
  private TestPorts() {}

  /** Échoue AVANT toute connexion si le port visé est l'un de ceux de la pile. */
  public static void requireTestPort(int port) {
    if (port >= 8080 && port <= 8088) {
      throw new AssertionError(
          "un test vise 127.0.0.1:" + port + " : port réservé à la pile déployée, jamais un test");
    }
  }
}
