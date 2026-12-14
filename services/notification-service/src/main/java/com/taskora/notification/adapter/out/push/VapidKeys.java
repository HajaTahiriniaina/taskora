package com.taskora.notification.adapter.out.push;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;
import java.util.regex.Pattern;

/** Paire VAPID validée (N-ADR-7). {@code toString()} sans aucune valeur. */
public final class VapidKeys {
  private static final Pattern BASE64URL = Pattern.compile("[A-Za-z0-9_-]+");
  private static final String INVALID_PUBLIC = "VAPID_PUBLIC_KEY est invalide.";
  private static final String INVALID_PRIVATE = "VAPID_PRIVATE_KEY est invalide.";
  private static final String MISMATCH = "VAPID_PUBLIC_KEY ne correspond pas à VAPID_PRIVATE_KEY.";

  private final String publicKey;
  private final ECPublicKey publicPoint;
  private final ECPrivateKey privateKey;

  private VapidKeys(String publicKey, ECPublicKey publicPoint, ECPrivateKey privateKey) {
    this.publicKey = publicKey;
    this.publicPoint = publicPoint;
    this.privateKey = privateKey;
  }

  /**
   * Lit et contrôle une paire au format d'{@code app:push:keys}.
   *
   * @param publicKey base64url sans remplissage, 65 octets
   * @param privateKey base64url sans remplissage, 32 octets
   * @return paire
   * @throws IllegalArgumentException format invalide ou paire incohérente, message sans valeur
   */
  public static VapidKeys of(String publicKey, String privateKey) {
    ECPublicKey publicPoint;
    try {
      publicPoint = P256.publicKey(decode(publicKey));
    } catch (IllegalArgumentException e) {
      // La cause n'est pas chaînée : elle pourrait citer un fragment de la valeur.
      throw new IllegalArgumentException(INVALID_PUBLIC);
    }
    ECPrivateKey secret;
    try {
      secret = P256.privateKey(decode(privateKey));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(INVALID_PRIVATE);
    }
    requireSamePair(publicPoint, secret);
    return new VapidKeys(publicKey, publicPoint, secret);
  }

  /**
   * Clé publique, chaîne configurée inchangée.
   *
   * @return clé publique
   */
  public String publicKey() {
    return publicKey;
  }

  /**
   * Clé publique.
   *
   * @return clé
   */
  public ECPublicKey publicPoint() {
    return publicPoint;
  }

  /**
   * Clé privée.
   *
   * @return clé
   */
  public ECPrivateKey privateKey() {
    return privateKey;
  }

  @Override
  public String toString() {
    return "VapidKeys[valeurs masquées]";
  }

  private static byte[] decode(String text) {
    if (!BASE64URL.matcher(text).matches()) {
      throw new IllegalArgumentException("base64url sans remplissage attendu");
    }
    return Base64.getUrlDecoder().decode(text);
  }

  /** Un message fixe signé par la clé privée doit se vérifier avec la clé publique. */
  private static void requireSamePair(ECPublicKey publicPoint, ECPrivateKey secret) {
    byte[] probe = "taskora-vapid".getBytes(StandardCharsets.US_ASCII);
    boolean valid;
    try {
      Signature signature = Signature.getInstance(VapidJwtSigner.ALGORITHM);
      signature.initSign(secret);
      signature.update(probe);
      byte[] signed = signature.sign();
      signature.initVerify(publicPoint);
      signature.update(probe);
      valid = signature.verify(signed);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("ES256 indisponible.", e);
    }
    if (!valid) {
      throw new IllegalArgumentException(MISMATCH);
    }
  }
}
