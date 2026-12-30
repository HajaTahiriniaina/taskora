package com.taskora.gateway.support;

import java.util.Locale;

/**
 * Adresses fixes des services Java (application.yml), écrites à la main : elles ne viennent pas de
 * l'implémentation.
 */
public final class JavaServices {
  private JavaServices() {}

  /** Adresse d'un service, par exemple BOARD → board:8080. */
  public static String address(String service) {
    if (!GatewayFixture.SERVICES.contains(service)) {
      throw new IllegalArgumentException("service inconnu : " + service);
    }
    return service.toLowerCase(Locale.ROOT) + ":8080";
  }
}
