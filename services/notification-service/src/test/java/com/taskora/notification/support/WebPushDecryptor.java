package com.taskora.notification.support;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPrivateKey;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Déchiffreur {@code aes128gcm} (RFC 8188, RFC 8291) <b>indépendant</b> du code de production : il
 * joue le rôle du navigateur. Vérifié lui-même sur le vecteur de la RFC ({@code
 * Rfc8291VectorTest}).
 */
public final class WebPushDecryptor {
  private WebPushDecryptor() {}

  /**
   * Résultat.
   *
   * @param salt sel
   * @param recordSize {@code rs}
   * @param senderPublic clé éphémère
   * @param record texte clair avec délimiteur et remplissage
   */
  public record Decrypted(byte[] salt, long recordSize, byte[] senderPublic, byte[] record) {
    /** Charge utile : sans les zéros de fin ni le délimiteur {@code 0x02}. */
    public byte[] payload() {
      return Arrays.copyOf(record, delimiterIndex());
    }

    /** Nombre de zéros après le délimiteur. */
    public int padding() {
      return record.length - delimiterIndex() - 1;
    }

    private int delimiterIndex() {
      int i = record.length - 1;
      while (i >= 0 && record[i] == 0) {
        i--;
      }
      if (i < 0 || record[i] != 2) {
        throw new AssertionError("délimiteur 0x02 du dernier enregistrement absent");
      }
      return i;
    }
  }

  private static byte[] hmac(byte[] key, byte[]... parts) throws GeneralSecurityException {
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key, "HmacSHA256"));
    for (byte[] p : parts) {
      mac.update(p);
    }
    return mac.doFinal();
  }

  private static byte[] label(String text) {
    return (text + "\0").getBytes(StandardCharsets.US_ASCII);
  }

  public static Decrypted decrypt(
      byte[] body, ECPrivateKey uaPrivate, byte[] uaPublic, byte[] authSecret) {
    try {
      ByteBuffer in = ByteBuffer.wrap(body);
      byte[] salt = new byte[16];
      in.get(salt);
      long rs = Integer.toUnsignedLong(in.getInt());
      byte[] asPublic = new byte[in.get() & 0xff];
      in.get(asPublic);
      byte[] cipherText = new byte[in.remaining()];
      in.get(cipherText);

      KeyAgreement ka = KeyAgreement.getInstance("ECDH");
      ka.init(uaPrivate);
      ka.doPhase(EcKeys.publicKey(asPublic), true);
      byte[] ecdh = ka.generateSecret();

      ByteArrayOutputStream info = new ByteArrayOutputStream();
      info.writeBytes(label("WebPush: info"));
      info.writeBytes(uaPublic);
      info.writeBytes(asPublic);
      byte[] one = {1};
      byte[] ikm = hmac(hmac(authSecret, ecdh), info.toByteArray(), one);
      byte[] prk = hmac(salt, ikm);
      byte[] cek = Arrays.copyOf(hmac(prk, label("Content-Encoding: aes128gcm"), one), 16);
      byte[] nonce = Arrays.copyOf(hmac(prk, label("Content-Encoding: nonce"), one), 12);

      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
      return new Decrypted(salt, rs, asPublic, c.doFinal(cipherText));
    } catch (GeneralSecurityException e) {
      throw new AssertionError("déchiffrement impossible : " + e.getClass().getSimpleName(), e);
    }
  }
}
