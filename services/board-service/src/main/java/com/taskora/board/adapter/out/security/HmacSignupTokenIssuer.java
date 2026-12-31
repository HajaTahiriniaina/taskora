package com.taskora.board.adapter.out.security;

// Format de jeton figé (docs/specs/mise-en-production.md, lot 1 ; P-ADR-2). Copie de l'émission
// « signup » d'identity-service (com.taskora.identity.adapter.out.security.HmacLinkTokens), qui le
// contrôle : toute modification vaut pour les deux ; le vecteur commun
// docs/contracts/fixtures/signup-token/vectors.json les tient ensemble.

import com.taskora.board.application.port.out.SignupTokenPort;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code base64url(charge) "." base64url(HMAC-SHA256(clé, "taskora:signup:" base64url(charge)))}
 * sans remplissage. Sans secret, aucun jeton.
 */
public class HmacSignupTokenIssuer implements SignupTokenPort {
  private static final String ALGORITHM = "HmacSHA256";
  private static final JsonMapper MAPPER = JsonMapper.builder().build();
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private final byte[] secret;

  /**
   * Crée l'émetteur.
   *
   * @param secret SIGNUP_INVITE_SECRET accepté, ou vide
   */
  public HmacSignupTokenIssuer(String secret) {
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  public Optional<String> issue(String email, Instant expiresAt) {
    if (secret.length == 0) {
      return Optional.empty();
    }
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("v", 1);
    payload.put("p", "signup");
    payload.put("e", email);
    payload.put("x", expiresAt.getEpochSecond());
    String encoded =
        ENCODER.encodeToString(MAPPER.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8));
    return Optional.of(encoded + "." + ENCODER.encodeToString(hmac("taskora:signup:" + encoded)));
  }

  private byte[] hmac(String message) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(new SecretKeySpec(secret, ALGORITHM));
      return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(ALGORITHM + " indisponible", e);
    }
  }
}
