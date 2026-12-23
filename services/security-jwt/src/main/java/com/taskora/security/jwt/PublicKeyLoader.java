package com.taskora.security.jwt;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Lecture de la clé publique RSA (PEM SPKI, {@code BEGIN PUBLIC KEY}). Aucun message d'erreur ne
 * contient le contenu d'un fichier de clé.
 */
public final class PublicKeyLoader {
  private static final String BEGIN = "-----BEGIN PUBLIC KEY-----";
  private static final String END = "-----END PUBLIC KEY-----";

  private PublicKeyLoader() {}

  /**
   * Lit une clé publique RSA.
   *
   * @param path fichier PEM
   * @return la clé publique
   * @throws IllegalStateException si le fichier est absent, illisible, vide, hors format, non RSA
   *     ou contient autre chose qu'une clé publique
   */
  public static RSAPublicKey fromPem(Path path) {
    String text;
    try {
      text = Files.readString(path, StandardCharsets.US_ASCII);
    } catch (IOException | RuntimeException e) {
      throw new IllegalStateException(
          "Clé publique JWT illisible (" + e.getClass().getSimpleName() + ")");
    }
    String trimmed = text.strip();
    if (!trimmed.startsWith(BEGIN) || !trimmed.endsWith(END)) {
      throw new IllegalStateException("Clé publique JWT : format PEM non pris en charge");
    }
    String base64 =
        trimmed.substring(BEGIN.length(), trimmed.length() - END.length()).replaceAll("\\s", "");
    PublicKey key;
    try {
      byte[] der = Base64.getDecoder().decode(base64);
      key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    } catch (IllegalArgumentException | GeneralSecurityException e) {
      throw new IllegalStateException(
          "Clé publique JWT illisible (" + e.getClass().getSimpleName() + ")");
    }
    if (key instanceof RSAPublicKey rsa) {
      return rsa;
    }
    throw new IllegalStateException("Clé publique JWT : une clé RSA est attendue");
  }
}
