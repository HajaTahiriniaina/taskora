package com.taskora.gateway.adapter.in.web;

/** Noms des attributs d'échange partagés par les filtres de la gateway. */
final class GatewayAttributes {
  /** Famille de la requête ({@code Family}), posée par {@link InternalPathGuard}. */
  static final String FAMILY = GatewayAttributes.class.getName() + ".family";

  private GatewayAttributes() {}

  /**
   * Chemin brut d'une requête (sans chaîne de requête).
   *
   * @param exchange échange en cours
   * @return le chemin tel que reçu
   */
  static String rawPath(org.springframework.web.server.ServerWebExchange exchange) {
    return exchange.getRequest().getURI().getRawPath();
  }

  /**
   * Indique si le chemin relève de {@code /api/}.
   *
   * @param rawPath chemin brut
   * @return vrai si la gateway doit le traiter
   */
  static boolean isApi(String rawPath) {
    return rawPath.startsWith("/api/");
  }
}
