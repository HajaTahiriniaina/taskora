package com.taskora.notification.adapter.out.push;

import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;

/** Paire VAPID validée (N-ADR-7). {@code toString()} sans aucune valeur. */
public final class VapidKeys {

  private VapidKeys() {}

  /**
   * Lit et contrôle une paire au format d'{@code app:push:keys}.
   *
   * @param publicKey base64url sans remplissage, 65 octets
   * @param privateKey base64url sans remplissage, 32 octets
   * @return paire
   * @throws IllegalArgumentException format invalide ou paire incohérente, message sans valeur
   */
  public static VapidKeys of(String publicKey, String privateKey) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Clé publique, chaîne configurée inchangée.
   *
   * @return clé publique
   */
  public String publicKey() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Clé publique.
   *
   * @return clé
   */
  public ECPublicKey publicPoint() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Clé privée.
   *
   * @return clé
   */
  public ECPrivateKey privateKey() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public String toString() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
