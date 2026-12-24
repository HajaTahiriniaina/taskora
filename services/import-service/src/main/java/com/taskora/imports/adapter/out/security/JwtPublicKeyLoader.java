package com.taskora.imports.adapter.out.security;

/*
 * Copie de JwtPublicKeyLoader de notification-service (N-ADR-11 point 1), I-ADR-9 point 1.
 */

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Chargement de {@code public.pem} seul ({@code JWT_PUBLIC_KEY_PATH}). Ni clé privée ni passphrase.
 * Échec : message sans contenu de clé ni chemin.
 */
public final class JwtPublicKeyLoader {
  private static final String BEGIN = "-----BEGIN PUBLIC KEY-----";
  private static final String END = "-----END PUBLIC KEY-----";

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
    String pem;
    try {
      pem = Files.readString(path, StandardCharsets.US_ASCII);
    } catch (IOException e) {
      throw new IllegalStateException("JWT_PUBLIC_KEY_PATH : clé publique illisible");
    }
    int begin = pem.indexOf(BEGIN);
    int end = pem.indexOf(END);
    if (begin < 0 || end < begin) {
      throw new IllegalStateException("JWT_PUBLIC_KEY_PATH : fichier sans clé publique PEM");
    }
    try {
      byte[] der =
          Base64.getMimeDecoder().decode(pem.substring(begin + BEGIN.length(), end).strip());
      return (RSAPublicKey)
          KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    } catch (GeneralSecurityException | IllegalArgumentException | ClassCastException e) {
      throw new IllegalStateException("JWT_PUBLIC_KEY_PATH : clé publique RSA invalide");
    }
  }
}
