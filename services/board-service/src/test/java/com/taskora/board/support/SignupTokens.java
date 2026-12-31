package com.taskora.board.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture et vérification d'un jeton d'inscription selon le format figé
 * (docs/specs/mise-en-production.md, lot 1), sans le code de production, et vecteur commun {@code
 * docs/contracts/fixtures/signup-token}.
 */
public final class SignupTokens {
  public static final Path VECTORS =
      Path.of("../../docs/contracts/fixtures/signup-token/vectors.json");

  private SignupTokens() {}

  public static JsonNode vectors() {
    try {
      return JsonMapper.builder().build().readTree(Files.readString(VECTORS));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Charge décodée (sans vérification). */
  public static JsonNode claims(String token) {
    return JsonMapper.builder()
        .build()
        .readTree(Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))));
  }

  /** Signature attendue d'un jeton {@code signup}, en base64url sans remplissage. */
  public static String signature(String secret, String encodedPayload) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return Base64.getUrlEncoder()
          .withoutPadding()
          .encodeToString(
              mac.doFinal(("taskora:signup:" + encodedPayload).getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
