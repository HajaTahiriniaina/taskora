package com.taskora.attachment.adapter.out.random;

import com.taskora.attachment.application.port.out.RandomHexPort;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * 16 octets de {@code SecureRandom} en hexadécimal minuscule ({@code bin2hex(random_bytes(16))}).
 */
public final class SecureRandomHex implements RandomHexPort {
  private final SecureRandom random;

  /**
   * Crée le générateur.
   *
   * @param random source d'aléa
   */
  public SecureRandomHex(SecureRandom random) {
    this.random = random;
  }

  @Override
  public String next() {
    byte[] bytes = new byte[16];
    random.nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }
}
