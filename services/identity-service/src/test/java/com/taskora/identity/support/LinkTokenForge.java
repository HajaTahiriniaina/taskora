package com.taskora.identity.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Jetons du format figé (docs/specs/mise-en-production.md, lot 1), écrits ici sans le code de
 * production, et lecture du vecteur commun {@code docs/contracts/fixtures/signup-token}.
 */
public final class LinkTokenForge {
  public static final String SECRET = "test-signup-secret-0123456789abcdef";
  public static final Path VECTORS =
      Path.of("../../docs/contracts/fixtures/signup-token/vectors.json");

  private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

  private LinkTokenForge() {}

  public static String payload(String usage, String email, long expiresAt) {
    return "{\"v\":1,\"p\":\"" + usage + "\",\"e\":\"" + email + "\",\"x\":" + expiresAt + "}";
  }

  public static String signup(String secret, String email, long expiresAt) {
    return sign(utf8(secret), "signup", payload("signup", email, expiresAt));
  }

  public static String reset(String secret, String passwordHash, String email, long expiresAt) {
    return sign(resetKey(secret, passwordHash), "reset", payload("reset", email, expiresAt));
  }

  public static byte[] resetKey(String secret, String passwordHash) {
    return hmac(utf8(secret), "taskora:reset-key:" + passwordHash);
  }

  /** Signe une charge quelconque (même malformée) pour l'usage donné. */
  public static String sign(byte[] key, String usage, String payload) {
    String encoded = B64.encodeToString(utf8(payload));
    return encoded + "." + B64.encodeToString(hmac(key, "taskora:" + usage + ":" + encoded));
  }

  /** Charge décodée d'un jeton (sans vérification). */
  public static JsonNode claims(String token) {
    return JsonMapper.builder()
        .build()
        .readTree(Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))));
  }

  public static JsonNode vectors() {
    try {
      return JsonMapper.builder().build().readTree(Files.readString(VECTORS));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static List<JsonNode> vectorCases(String section) {
    List<JsonNode> out = new ArrayList<>();
    vectors().get(section).forEach(out::add);
    if (out.isEmpty()) {
      throw new IllegalStateException("vecteur commun sans cas : " + section);
    }
    return out;
  }

  private static byte[] utf8(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] hmac(byte[] key, String message) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      return mac.doFinal(utf8(message));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
