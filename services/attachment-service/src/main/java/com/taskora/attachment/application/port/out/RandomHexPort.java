package com.taskora.attachment.application.port.out;

/** Partie aléatoire des clés : 16 octets de {@code SecureRandom} en hexadécimal minuscule. */
public interface RandomHexPort {
  /**
   * Tire une valeur.
   *
   * @return 32 caractères {@code [0-9a-f]}
   */
  String next();
}
