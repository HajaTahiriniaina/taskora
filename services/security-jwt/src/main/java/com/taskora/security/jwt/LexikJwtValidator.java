package com.taskora.security.jwt;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.SignedJWT;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Validation au format Lexik, précédence d'identity (A1 point 3) : jeton illisible → INVALID ; now
 * ≥ exp → EXPIRED (l'emporte sur tout le reste, signature comprise) ; exp absent, iat futur, alg ≠
 * RS256, signature fausse, nbf futur → INVALID. Tolérance 0 s. Un jeton sans {@code username} est
 * accepté : c'est au service de le refuser.
 */
public final class LexikJwtValidator {
  /**
   * Grammaire de {@code is_numeric} en PHP 8 : espaces ASCII de tête et de fin, signe facultatif,
   * décimal (partie entière ou fractionnaire), exposant facultatif ; rien d'autre.
   */
  private static final Pattern PHP_NUMERIC =
      Pattern.compile(
          "^[ \\t\\n\\r\\x0B\\f]*"
              + "[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?"
              + "[ \\t\\n\\r\\x0B\\f]*$");

  private static final JwtValidation.Rejected INVALID =
      new JwtValidation.Rejected(LexikError.INVALID);
  private static final JwtValidation.Rejected EXPIRED =
      new JwtValidation.Rejected(LexikError.EXPIRED);

  private final RSASSAVerifier verifier;
  private final Clock clock;

  /**
   * Crée un validateur.
   *
   * @param key clé publique RS256
   * @param clock horloge (injectable pour les tests)
   */
  public LexikJwtValidator(RSAPublicKey key, Clock clock) {
    this.verifier = new RSASSAVerifier(key);
    this.clock = clock;
  }

  /**
   * Valide un jeton.
   *
   * @param token jeton compact (trois parties)
   * @return accepté (nom d'utilisateur, expiration) ou refusé (motif Lexik)
   */
  public JwtValidation validate(String token) {
    String[] parts = token.split("\\.", -1);
    if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty()) {
      return INVALID;
    }
    Map<String, Object> header = json(parts[0]);
    Map<String, Object> claims = json(parts[1]);
    if (header == null || claims == null) {
      return INVALID;
    }
    long now = clock.instant().getEpochSecond();
    Double exp;
    Double iat;
    Double nbf;
    try {
      exp = numericDate(claims, "exp");
      if (exp != null && now >= exp) {
        return EXPIRED;
      }
      if (exp == null) {
        return INVALID;
      }
      iat = numericDate(claims, "iat");
      if (iat != null && iat > now) {
        return INVALID;
      }
      // alg vérifié avant toute opération cryptographique : seul RS256 est accepté.
      if (!JWSAlgorithm.RS256.getName().equals(header.get("alg"))) {
        return INVALID;
      }
      if (!signatureValid(token)) {
        return INVALID;
      }
      nbf = numericDate(claims, "nbf");
    } catch (IllegalArgumentException e) {
      return INVALID;
    }
    if (nbf != null && nbf > now) {
      return INVALID;
    }
    Object username = claims.get("username");
    return new JwtValidation.Valid(
        username == null ? "" : String.valueOf(username), Instant.ofEpochSecond(exp.longValue()));
  }

  private boolean signatureValid(String token) {
    try {
      return SignedJWT.parse(token).verify(verifier);
    } catch (Exception e) {
      return false;
    }
  }

  private static @Nullable Map<String, Object> json(String part) {
    try {
      return JSONObjectUtils.parse(new Base64URL(part).decodeToString());
    } catch (Exception e) {
      return null;
    }
  }

  /**
   * Date numérique comme {@code lcobucci/jwt} : nombre JSON, ou chaîne conforme à {@code
   * is_numeric} de PHP 8 ; {@code NaN}, {@code Infinity}, hexadécimal, suffixe et valeur non finie
   * refusés ; absente → null.
   */
  private static @Nullable Double numericDate(Map<String, Object> claims, String name) {
    Object value = claims.get(name);
    if (value == null) {
      return null;
    }
    double date;
    if (value instanceof Number number) {
      date = number.doubleValue();
    } else if (value instanceof String text && PHP_NUMERIC.matcher(text).matches()) {
      date = Double.parseDouble(text.strip());
    } else {
      throw new IllegalArgumentException("date non numérique");
    }
    if (!Double.isFinite(date)) {
      throw new IllegalArgumentException("date non finie");
    }
    return date;
  }
}
