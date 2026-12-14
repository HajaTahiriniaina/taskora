package com.taskora.notification.adapter.out.push;

import java.security.KeyPair;
import java.security.SecureRandom;

/** Chiffrement {@code aes128gcm} (RFC 8188, RFC 8291), N-ADR-4. */
public final class Aes128GcmEncryptor {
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
    throw new UnsupportedOperationException("BackCodeur");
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
    throw new UnsupportedOperationException("BackCodeur");
  }
}
