package com.taskora.gateway.domain.routing;

/**
 * Routes publiques (G-ADR-6 point 1), comme {@code access_control} de Symfony : préfixes {@code
 * /api/auth} et {@code /api/health}. Le chemin brut ET le chemin décodé normalisé doivent
 * correspondre : {@code /api/auth/../me} n'est jamais public.
 */
public final class PublicRoutes {
  private static final String[] PREFIXES = {"/api/auth", "/api/health"};

  private PublicRoutes() {}

  /**
   * Indique si la gateway ignore le jeton sur ce chemin.
   *
   * @param rawPath chemin brut de la requête
   * @return vrai pour une route publique
   */
  public static boolean isPublic(String rawPath) {
    String normalized = RequestPath.decodedNormalized(rawPath);
    for (String prefix : PREFIXES) {
      if (rawPath.startsWith(prefix) && normalized.startsWith(prefix)) {
        return true;
      }
    }
    return false;
  }
}
