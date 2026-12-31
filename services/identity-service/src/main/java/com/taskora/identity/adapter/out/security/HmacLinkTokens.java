package com.taskora.identity.adapter.out.security;

// Format de jeton figé (docs/specs/mise-en-production.md, lot 1 ; P-ADR-1). L'émission « signup »
// est copiée dans board-service (com.taskora.board.adapter.out.security.HmacSignupTokenIssuer) :
// toute modification vaut pour les deux ; le vecteur commun
// docs/contracts/fixtures/signup-token/vectors.json les tient ensemble.

import com.taskora.identity.application.port.out.LinkTokenPort;
import com.taskora.identity.domain.model.Email;
import com.taskora.identity.domain.model.HashedPassword;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code base64url(charge) "." base64url(HMAC-SHA256(clé, "taskora:" usage ":" base64url(charge)))}
 * sans remplissage. Sans secret, rien n'est accepté ni émis.
 */
public class HmacLinkTokens implements LinkTokenPort {
  private static final String ALGORITHM = "HmacSHA256";
  private static final String SIGNUP = "signup";
  private static final String RESET = "reset";
  private static final int VERSION = 1;
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private final byte[] secret;

  public HmacLinkTokens(String secret) {
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  public boolean isValidSignup(String token, Email email, Instant now) {
    return secret.length > 0 && isValid(secret, SIGNUP, token, email, now);
  }

  @Override
  public boolean isValidReset(String token, Email email, HashedPassword currentHash, Instant now) {
    return secret.length > 0 && isValid(resetKey(currentHash), RESET, token, email, now);
  }

  @Override
  public Optional<String> claimedResetEmail(String token) {
    int dot = separator(token);
    if (dot < 0) {
      return Optional.empty();
    }
    Claims claims = read(token.substring(0, dot));
    return claims != null && RESET.equals(claims.usage())
        ? Optional.of(claims.email())
        : Optional.empty();
  }

  @Override
  public String issueSignup(Email email, Instant expiresAt) {
    requireSecret();
    return issue(secret, SIGNUP, email, expiresAt);
  }

  @Override
  public String issueReset(Email email, HashedPassword currentHash, Instant expiresAt) {
    requireSecret();
    return issue(resetKey(currentHash), RESET, email, expiresAt);
  }

  private void requireSecret() {
    if (secret.length == 0) {
      throw new IllegalStateException("SIGNUP_INVITE_SECRET n'est pas défini.");
    }
  }

  private byte[] resetKey(HashedPassword currentHash) {
    return hmac(secret, "taskora:reset-key:" + currentHash.value());
  }

  private static String issue(byte[] key, String usage, Email email, Instant expiresAt) {
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("v", VERSION);
    payload.put("p", usage);
    payload.put("e", email.value());
    payload.put("x", expiresAt.getEpochSecond());
    String encoded =
        ENCODER.encodeToString(MAPPER.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8));
    return encoded + "." + signature(key, usage, encoded);
  }

  /** La signature est comparée avant toute interprétation de la charge. */
  private static boolean isValid(byte[] key, String usage, String token, Email email, Instant now) {
    int dot = separator(token);
    if (dot < 0) {
      return false;
    }
    String encoded = token.substring(0, dot);
    if (!MessageDigest.isEqual(
        signature(key, usage, encoded).getBytes(StandardCharsets.UTF_8),
        token.substring(dot + 1).getBytes(StandardCharsets.UTF_8))) {
      return false;
    }
    Claims claims = read(encoded);
    return claims != null
        && usage.equals(claims.usage())
        && email.value().equals(claims.email())
        && now.getEpochSecond() < claims.expiresAt();
  }

  /** Position du point unique entre charge et signature, ou -1. */
  private static int separator(String token) {
    int dot = token.indexOf('.');
    return dot > 0 && token.indexOf('.', dot + 1) < 0 ? dot : -1;
  }

  private static String signature(byte[] key, String usage, String encodedPayload) {
    return ENCODER.encodeToString(hmac(key, "taskora:" + usage + ":" + encodedPayload));
  }

  private static byte[] hmac(byte[] key, String message) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(new SecretKeySpec(key, ALGORITHM));
      return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(ALGORITHM + " indisponible", e);
    }
  }

  private record Claims(String usage, String email, long expiresAt) {}

  private static @Nullable Claims read(String encodedPayload) {
    JsonNode node;
    try {
      node = MAPPER.readTree(Base64.getUrlDecoder().decode(encodedPayload));
    } catch (IllegalArgumentException | JacksonException e) {
      return null;
    }
    JsonNode version = node.get("v");
    JsonNode usage = node.get("p");
    JsonNode email = node.get("e");
    JsonNode expiry = node.get("x");
    if (version == null
        || !version.isIntegralNumber()
        || !version.canConvertToInt()
        || version.intValue() != VERSION
        || usage == null
        || !usage.isString()
        || email == null
        || !email.isString()
        || expiry == null
        || !expiry.isIntegralNumber()
        || !expiry.canConvertToLong()) {
      return null;
    }
    return new Claims(usage.stringValue(), email.stringValue(), expiry.longValue());
  }
}
