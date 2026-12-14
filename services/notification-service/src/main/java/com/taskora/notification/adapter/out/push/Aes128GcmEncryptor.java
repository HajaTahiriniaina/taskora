package com.taskora.notification.adapter.out.push;

import com.taskora.notification.domain.push.PaddingRule;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Chiffrement {@code aes128gcm} (RFC 8188, RFC 8291), N-ADR-4. */
public final class Aes128GcmEncryptor {
  private static final int SALT_LENGTH = 16;
  private static final int RECORD_SIZE = 4096;
  private static final int KEY_LENGTH = 16;
  private static final int NONCE_LENGTH = 12;
  private static final int TAG_BITS = 128;
  private static final String HMAC = "HmacSHA256";

  private final SecureRandom random;

  /**
   * Crée le chiffreur.
   *
   * @param random source d'aléa (sel, clé éphémère)
   */
  public Aes128GcmEncryptor(SecureRandom random) {
    this.random = random;
  }

  /**
   * Chiffre une charge utile complétée par {@code PaddingRule}, sel et clé éphémère neufs.
   *
   * @param payload charge utile en clair
   * @param p256dh clé publique du navigateur (base64url)
   * @param auth secret d'authentification (base64url)
   * @return corps de la requête
   * @throws IllegalArgumentException clé indécodable ou hors de la courbe, charge trop grande
   */
  public byte[] encrypt(byte[] payload, String p256dh, String auth) {
    byte[] receiverPublic = decode(p256dh);
    byte[] authSecret = decode(auth);
    if (authSecret.length == 0) {
      throw new IllegalArgumentException("Secret d'authentification vide.");
    }
    byte[] record = PaddingRule.record(payload);
    byte[] salt = new byte[SALT_LENGTH];
    random.nextBytes(salt);
    return encryptRecord(record, receiverPublic, authSecret, salt, ephemeralKeys());
  }

  /**
   * Chiffre un enregistrement déjà délimité, avec sel et clé éphémère imposés (vecteurs RFC 8291).
   *
   * @param record texte clair, délimiteur et remplissage compris
   * @param receiverPublic point non compressé de 65 octets
   * @param authSecret secret d'authentification
   * @param salt sel de 16 octets
   * @param senderKeys paire éphémère P-256
   * @return en-tête ({@code sel ‖ rs ‖ idlen ‖ clé}) puis chiffré et étiquette
   */
  public byte[] encryptRecord(
      byte[] record, byte[] receiverPublic, byte[] authSecret, byte[] salt, KeyPair senderKeys) {
    ECPublicKey receiver = P256.publicKey(receiverPublic);
    byte[] senderPublic = P256.raw((ECPublicKey) senderKeys.getPublic());
    try {
      KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
      agreement.init(senderKeys.getPrivate());
      agreement.doPhase(receiver, true);
      byte[] shared = agreement.generateSecret();

      ByteArrayOutputStream keyInfo = new ByteArrayOutputStream();
      keyInfo.writeBytes(label("WebPush: info"));
      keyInfo.writeBytes(receiverPublic);
      keyInfo.writeBytes(senderPublic);
      byte[] ikm = expand(hmac(authSecret, shared), keyInfo.toByteArray());
      byte[] prk = hmac(salt, ikm);
      byte[] key = Arrays.copyOf(expand(prk, label("Content-Encoding: aes128gcm")), KEY_LENGTH);
      byte[] nonce = Arrays.copyOf(expand(prk, label("Content-Encoding: nonce")), NONCE_LENGTH);

      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.ENCRYPT_MODE,
          new SecretKeySpec(key, "AES"),
          new GCMParameterSpec(TAG_BITS, nonce));
      byte[] encrypted = cipher.doFinal(record);

      return ByteBuffer.allocate(salt.length + 4 + 1 + senderPublic.length + encrypted.length)
          .put(salt)
          .putInt(RECORD_SIZE)
          .put((byte) senderPublic.length)
          .put(senderPublic)
          .put(encrypted)
          .array();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Chiffrement aes128gcm indisponible.", e);
    }
  }

  private KeyPair ephemeralKeys() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
      generator.initialize(new ECGenParameterSpec(P256.CURVE), random);
      return generator.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Courbe P-256 indisponible.", e);
    }
  }

  /** Base64url ou standard, comme {@code Base64Url::decode} de PHP. */
  private static byte[] decode(String text) {
    return Base64.getDecoder().decode(text.replace('-', '+').replace('_', '/'));
  }

  private static byte[] label(String text) {
    return (text + '\0').getBytes(StandardCharsets.US_ASCII);
  }

  /** HKDF-Expand d'un seul bloc (RFC 5869). */
  private static byte[] expand(byte[] key, byte[] info) throws GeneralSecurityException {
    byte[] input = Arrays.copyOf(info, info.length + 1);
    input[info.length] = 1;
    return hmac(key, input);
  }

  private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
    Mac mac = Mac.getInstance(HMAC);
    mac.init(new SecretKeySpec(key, HMAC));
    return mac.doFinal(data);
  }
}
