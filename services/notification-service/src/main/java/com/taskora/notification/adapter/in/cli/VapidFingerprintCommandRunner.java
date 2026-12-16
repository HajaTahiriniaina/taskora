package com.taskora.notification.adapter.in.cli;

/** Mode {@code --notification.vapid-fingerprint} (N-ADR-12 point 7). Squelette de T2. */
public final class VapidFingerprintCommandRunner {
  /** Argument qui demande le mode. */
  public static final String MODE_ARG = "--notification.vapid-fingerprint";

  private VapidFingerprintCommandRunner() {}

  /**
   * Point d'entrée du mode.
   *
   * @param args arguments de {@code main}
   * @return code de sortie (0, ou 1 si la configuration est refusée)
   */
  public static int run(String... args) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
