package com.taskora.notification.support;

import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;

/** Navigateur simulé : paire P-256 et secret d'authentification synthétiques. */
public record Browser(ECPrivateKey privateKey, byte[] publicRaw, byte[] authSecret) {

  public static Browser create() {
    KeyPair pair = EcKeys.generate();
    byte[] auth = new byte[16];
    new SecureRandom().nextBytes(auth);
    return new Browser(
        (ECPrivateKey) pair.getPrivate(), EcKeys.raw((ECPublicKey) pair.getPublic()), auth);
  }

  public String p256dh() {
    return EcKeys.b64(publicRaw);
  }

  public String auth() {
    return EcKeys.b64(authSecret);
  }

  public WebPushDecryptor.Decrypted decrypt(byte[] body) {
    return WebPushDecryptor.decrypt(body, privateKey, publicRaw, authSecret);
  }
}
