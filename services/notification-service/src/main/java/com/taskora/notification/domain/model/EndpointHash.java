package com.taskora.notification.domain.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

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
    return of(endpoint.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Hachage d'octets.
   *
   * @param endpoint octets
   * @return 64 caractères hexadécimaux
   */
  public static String of(byte[] endpoint) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(endpoint));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 indisponible", e);
    }
  }
}
