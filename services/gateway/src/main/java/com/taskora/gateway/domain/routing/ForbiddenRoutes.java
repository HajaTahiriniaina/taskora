package com.taskora.gateway.domain.routing;

/**
 * Chemins {@code /internal/**} et {@code /api/internal/**} (G-ADR-6 point 5), jamais routés vers un
 * service : la gateway répond 404. La comparaison porte sur la forme canonique du chemin (décodage
 * répété, paramètres de chemin retirés, {@code //}, {@code .} et {@code ..} résolus).
 */
public final class ForbiddenRoutes {
  private static final String[] ROOTS = {"/internal", "/api/internal"};

  private ForbiddenRoutes() {}

  /**
   * Indique si le chemin est interne.
   *
   * @param rawPath chemin brut de la requête
   * @return vrai pour un chemin interne
   */
  public static boolean isInternal(String rawPath) {
    String canonical = RequestPath.canonical(rawPath);
    for (String root : ROOTS) {
      if (canonical.equals(root) || canonical.startsWith(root + "/")) {
        return true;
      }
    }
    return false;
  }
}
