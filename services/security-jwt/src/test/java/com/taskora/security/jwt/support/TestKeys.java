package com.taskora.security.jwt.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/** Paires de clés générées à l'exécution (aucun secret dans le dépôt) et écrites en PEM. */
public final class TestKeys {
  private final KeyPair keyPair;

  private TestKeys(KeyPair keyPair) {
    this.keyPair = keyPair;
  }

  public static TestKeys generate() {
    return new TestKeys(newKeyPair("RSA", 2048));
  }

  public static KeyPair newKeyPair(String algorithm, int size) {
    try {
      KeyPairGenerator gen = KeyPairGenerator.getInstance(algorithm);
      gen.initialize(size);
      return gen.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public RSAPublicKey publicKey() {
    return (RSAPublicKey) keyPair.getPublic();
  }

  public RSAPrivateKey privateKey() {
    return (RSAPrivateKey) keyPair.getPrivate();
  }

  public String publicPemText() {
    return pem("PUBLIC KEY", keyPair.getPublic().getEncoded());
  }

  public static String pem(String label, byte[] der) {
    String body =
        Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
    return "-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----\n";
  }

  public static Path write(Path dir, String name, String content) {
    try {
      Path file = dir.resolve(name);
      Files.writeString(file, content, StandardCharsets.US_ASCII);
      return file;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public Path writePublicPem(Path dir, String name) {
    return write(dir, name, publicPemText());
  }
}
