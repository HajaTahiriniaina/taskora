package com.taskora.notification.config;

import java.nio.file.Path;
import java.security.interfaces.RSAPublicKey;

/**
 * Chargement de {@code public.pem} seul ({@code JWT_PUBLIC_KEY_PATH}, N-ADR-11 point 1) : {@code
 * KeyFactory} et {@code X509EncodedKeySpec} restent dans {@code ..config..} (règle « cryptographie
 * confinée »). Squelette de T1 (BackTesteur).
 */
public final class JwtPublicKeyLoader {
  private JwtPublicKeyLoader() {}

  /**
   * Lit une clé publique RSA PEM ({@code BEGIN PUBLIC KEY}).
   *
   * @param path chemin
   * @return clé publique
   * @throws IllegalStateException fichier illisible ou sans clé publique RSA, message sans contenu
   *     de clé
   */
  public static RSAPublicKey load(Path path) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
