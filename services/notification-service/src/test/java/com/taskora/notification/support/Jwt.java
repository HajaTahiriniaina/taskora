package com.taskora.notification.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Jetons de test au format Lexik (RS256, {@code username}, {@code roles}, {@code uid} pour
 * identity-service) signés par une paire RSA générée à l'exécution : seule la clé <b>publique</b>
 * est écrite (fichier fourni à {@code JWT_PUBLIC_KEY_PATH}). Aucun secret réel.
 */
public final class Jwt {
  public static final long TTL = 604_800L;
  private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final KeyPair PAIR = newKeyPair();
  private static final Path PUBLIC_PEM = writePublicKey(PAIR);

  private Jwt() {}

  /** Fichier PEM de la clé publique (valeur de {@code JWT_PUBLIC_KEY_PATH}). */
  public static String publicKeyPath() {
    return PUBLIC_PEM.toString();
  }

  private static KeyPair newKeyPair() {
    try {
      KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
      gen.initialize(2048);
      return gen.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Path writePublicKey(KeyPair pair) {
    try {
      Path dir = Files.createTempDirectory("notif-jwt-");
      Path pub = dir.resolve("public.pem");
      String body =
          Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
              .encodeToString(pair.getPublic().getEncoded());
      Files.writeString(
          pub, "-----BEGIN PUBLIC KEY-----\n" + body + "\n-----END PUBLIC KEY-----\n");
      dir.toFile().deleteOnExit();
      pub.toFile().deleteOnExit();
      return pub;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Map<String, Object> header(String alg) {
    Map<String, Object> h = new LinkedHashMap<>();
    h.put("typ", "JWT");
    h.put("alg", alg);
    return h;
  }

  private static Map<String, Object> claims(String username, Integer uid, long shiftSeconds) {
    Map<String, Object> c = new LinkedHashMap<>();
    long now = Instant.now().getEpochSecond();
    c.put("iat", now + shiftSeconds);
    c.put("exp", now + shiftSeconds + TTL);
    c.put("roles", List.of("ROLE_USER"));
    c.put("username", username);
    if (uid != null) {
      c.put("uid", uid);
    }
    return c;
  }

  /** Jeton émis par Symfony (sans {@code uid}). */
  public static String symfony(String email) {
    return sign(header("RS256"), claims(email, null, 0), PAIR.getPrivate());
  }

  /** Jeton émis par identity-service ({@code uid} ajouté). */
  public static String identity(String email, int uid) {
    return sign(header("RS256"), claims(email, uid, 0), PAIR.getPrivate());
  }

  /** Jeton expiré (exp passé de 10 secondes). */
  public static String expired(String email) {
    Map<String, Object> c = claims(email, null, -TTL - 10);
    return sign(header("RS256"), c, PAIR.getPrivate());
  }

  /** Jeton à la signature altérée d'un bit. */
  public static String tampered(String email) {
    String token = symfony(email);
    int dot = token.lastIndexOf('.');
    byte[] sig = Base64.getUrlDecoder().decode(token.substring(dot + 1));
    sig[sig.length / 2] ^= 0x01;
    return token.substring(0, dot + 1) + B64.encodeToString(sig);
  }

  /** Jeton signé par une autre paire RSA. */
  public static String signedByOtherKey(String email) {
    return sign(header("RS256"), claims(email, null, 0), newKeyPair().getPrivate());
  }

  /** Jeton {@code alg: none}. */
  public static String algNone(String email) {
    return encode(header("none")) + "." + encode(claims(email, null, 0)) + ".";
  }

  /** Jeton valide dont l'utilisateur n'existe pas dans {@code taskora.user}. */
  public static String unknownUser() {
    return symfony("inconnu-" + Sentinels.hex(4) + "@notification-it.exemple.test");
  }

  private static String sign(
      Map<String, Object> header, Map<String, Object> claims, PrivateKey key) {
    String signingInput = encode(header) + "." + encode(claims);
    try {
      Signature s = Signature.getInstance("SHA256withRSA");
      s.initSign(key);
      s.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      return signingInput + "." + B64.encodeToString(s.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String encode(Map<String, Object> part) {
    return B64.encodeToString(JSON.writeValueAsString(part).getBytes(StandardCharsets.UTF_8));
  }
}
