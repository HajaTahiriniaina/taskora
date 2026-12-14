package com.taskora.notification.adapter.out.push;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

/** Clés P-256 au format brut du Web Push : point non compressé et scalaire. */
final class P256 {
  static final String CURVE = "secp256r1";
  static final int PUBLIC_LENGTH = 65;
  static final int PRIVATE_LENGTH = 32;
  private static final int COORDINATE_LENGTH = 32;
  private static final ECParameterSpec PARAMETERS = parameters();

  private P256() {}

  /** Point {@code 0x04 ‖ X ‖ Y}, contrôlé sur la courbe. */
  static ECPublicKey publicKey(byte[] raw) {
    if (raw.length != PUBLIC_LENGTH || raw[0] != 4) {
      throw new IllegalArgumentException("Point P-256 non compressé attendu.");
    }
    BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 1 + COORDINATE_LENGTH));
    BigInteger y = new BigInteger(1, Arrays.copyOfRange(raw, 1 + COORDINATE_LENGTH, raw.length));
    requireOnCurve(x, y);
    try {
      return (ECPublicKey)
          KeyFactory.getInstance("EC")
              .generatePublic(new ECPublicKeySpec(new ECPoint(x, y), PARAMETERS));
    } catch (GeneralSecurityException e) {
      throw new IllegalArgumentException("Clé publique P-256 refusée.", e);
    }
  }

  /** Scalaire de 32 octets dans {@code [1, n−1]}. */
  static ECPrivateKey privateKey(byte[] raw) {
    BigInteger s = new BigInteger(1, raw);
    if (raw.length != PRIVATE_LENGTH
        || s.signum() == 0
        || s.compareTo(PARAMETERS.getOrder()) >= 0) {
      throw new IllegalArgumentException("Scalaire P-256 attendu.");
    }
    try {
      return (ECPrivateKey)
          KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(s, PARAMETERS));
    } catch (GeneralSecurityException e) {
      throw new IllegalArgumentException("Clé privée P-256 refusée.", e);
    }
  }

  /** Point non compressé de 65 octets d'une clé publique. */
  static byte[] raw(ECPublicKey key) {
    byte[] out = new byte[PUBLIC_LENGTH];
    out[0] = 4;
    copyCoordinate(key.getW().getAffineX(), out, 1);
    copyCoordinate(key.getW().getAffineY(), out, 1 + COORDINATE_LENGTH);
    return out;
  }

  private static void copyCoordinate(BigInteger value, byte[] out, int at) {
    byte[] bytes = value.toByteArray();
    int length = Math.min(bytes.length, COORDINATE_LENGTH);
    System.arraycopy(bytes, bytes.length - length, out, at + COORDINATE_LENGTH - length, length);
  }

  private static void requireOnCurve(BigInteger x, BigInteger y) {
    BigInteger p = ((ECFieldFp) PARAMETERS.getCurve().getField()).getP();
    BigInteger right =
        x.pow(3)
            .add(PARAMETERS.getCurve().getA().multiply(x))
            .add(PARAMETERS.getCurve().getB())
            .mod(p);
    if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0 || !y.pow(2).mod(p).equals(right)) {
      throw new IllegalArgumentException("Point hors de la courbe P-256.");
    }
  }

  private static ECParameterSpec parameters() {
    try {
      AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
      parameters.init(new ECGenParameterSpec(CURVE));
      return parameters.getParameterSpec(ECParameterSpec.class);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Courbe P-256 indisponible.", e);
    }
  }
}
