package com.taskora.notification.domain.model;

/** {@code PushSubscription::hash} : SHA-256 en hexadécimal. */
public final class EndpointHash {

  private EndpointHash() {}

  /**
   * Hachage des octets UTF-8 de l'endpoint.
   *
   * @param endpoint endpoint
   * @return 64 caractères hexadécimaux
   */
  public static String of(String endpoint) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Hachage d'octets.
   *
   * @param endpoint octets
   * @return 64 caractères hexadécimaux
   */
  public static String of(byte[] endpoint) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
