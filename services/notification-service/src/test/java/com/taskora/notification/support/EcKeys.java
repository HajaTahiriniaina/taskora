package com.taskora.notification.support;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Clés P-256 de test, indépendantes du code de production. Toutes les clés sont générées à
 * l'exécution (ou viennent des vecteurs publics de la RFC 8291) : aucune clé réelle.
 */
public final class EcKeys {
  private EcKeys() {}

  public static String b64(byte[] data) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
  }

  public static byte[] unb64(String text) {
    return Base64.getUrlDecoder().decode(text);
  }

  private static ECParameterSpec p256() throws GeneralSecurityException {
    AlgorithmParameters p = AlgorithmParameters.getInstance("EC");
    p.init(new ECGenParameterSpec("secp256r1"));
    return p.getParameterSpec(ECParameterSpec.class);
  }

  public static KeyPair generate() {
    try {
      KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
      g.initialize(new ECGenParameterSpec("secp256r1"));
      return g.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Point non compressé de 65 octets → clé publique. */
  public static ECPublicKey publicKey(byte[] raw) {
    try {
      ECPoint w =
          new ECPoint(
              new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)),
              new BigInteger(1, Arrays.copyOfRange(raw, 33, 65)));
      return (ECPublicKey)
          KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(w, p256()));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Scalaire de 32 octets → clé privée. */
  public static ECPrivateKey privateKey(byte[] raw) {
    try {
      return (ECPrivateKey)
          KeyFactory.getInstance("EC")
              .generatePrivate(new ECPrivateKeySpec(new BigInteger(1, raw), p256()));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private static byte[] fixed(BigInteger value, int length) {
    byte[] b = value.toByteArray();
    byte[] out = new byte[length];
    int n = Math.min(b.length, length);
    System.arraycopy(b, b.length - n, out, length - n, n);
    return out;
  }

  /** Point non compressé {@code 0x04 ‖ X ‖ Y}. */
  public static byte[] raw(ECPublicKey key) {
    byte[] out = new byte[65];
    out[0] = 4;
    System.arraycopy(fixed(key.getW().getAffineX(), 32), 0, out, 1, 32);
    System.arraycopy(fixed(key.getW().getAffineY(), 32), 0, out, 33, 32);
    return out;
  }

  public static byte[] raw(ECPrivateKey key) {
    return fixed(key.getS(), 32);
  }

  /** Paire au format des variables VAPID (base64url sans remplissage). */
  public record VapidStrings(String publicKey, String privateKey) {
    public static VapidStrings generate() {
      KeyPair p = EcKeys.generate();
      return new VapidStrings(
          b64(raw((ECPublicKey) p.getPublic())), b64(raw((ECPrivateKey) p.getPrivate())));
    }
  }
}
