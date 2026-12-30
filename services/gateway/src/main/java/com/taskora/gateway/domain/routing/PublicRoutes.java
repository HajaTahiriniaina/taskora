package com.taskora.gateway.domain.routing;

/**
 * Routes publiques (G-ADR-6 point 1) : préfixes {@code /api/auth} et {@code /api/health}. Le chemin
 * brut, le chemin décodé normalisé ET la forme canonique doivent correspondre : ni {@code
 * /api/auth/../me} ni {@code /api/auth/..;/me} ne sont publics. Un chemin public sans service
 * reçoit le 404 de la gateway.
 */
public final class PublicRoutes {
  private static final String HEALTH = "/api/health";
  private static final String[] PREFIXES = {"/api/auth", HEALTH};

  private PublicRoutes() {}

  /**
   * Indique si le chemin est celui de la santé publique, sous la forme que compare {@link
   * RouteTable}.
   *
   * @param rawPath chemin brut de la requête
   * @return vrai pour {@code /api/health} exactement, une fois décodé et normalisé
   */
  public static boolean isHealth(String rawPath) {
    return HEALTH.equals(RequestPath.decodedNormalized(rawPath));
  }

  /**
   * Indique si la gateway ignore le jeton sur ce chemin.
   *
   * @param rawPath chemin brut de la requête
   * @return vrai pour une route publique
   */
  public static boolean isPublic(String rawPath) {
    String normalized = RequestPath.decodedNormalized(rawPath);
    String canonical = RequestPath.canonical(rawPath);
    for (String prefix : PREFIXES) {
      if (rawPath.startsWith(prefix)
          && normalized.startsWith(prefix)
          && canonical.startsWith(prefix)) {
        return true;
      }
    }
    return false;
  }
}
