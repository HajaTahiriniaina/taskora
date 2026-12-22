package com.taskora.gateway.support;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Jetons au format Lexik, valides ou malveillants, signés à l'exécution (heure système). */
public final class TokenFactory {
  public static final long TTL = 604_800L;
  private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

  private final TestKeys keys;
  private final Clock clock = Clock.systemUTC();

  public TokenFactory(TestKeys keys) {
    this.keys = keys;
  }

  private long now() {
    return clock.instant().getEpochSecond();
  }

  private static Map<String, Object> header(String alg) {
    Map<String, Object> h = new LinkedHashMap<>();
    h.put("typ", "JWT");
    h.put("alg", alg);
    return h;
  }

  private Map<String, Object> claims(String username) {
    Map<String, Object> c = new LinkedHashMap<>();
    c.put("iat", now());
    c.put("exp", now() + TTL);
    c.put("roles", List.of("ROLE_USER"));
    c.put("username", username);
    return c;
  }

  public String valid(String username) {
    return sign(header("RS256"), claims(username), keys.privateKey(), "SHA256withRSA");
  }

  public String expired(String username) {
    Map<String, Object> c = claims(username);
    c.put("iat", now() - TTL - 10);
    c.put("exp", now() - 10);
    return sign(header("RS256"), c, keys.privateKey(), "SHA256withRSA");
  }

  public String expiredWithBadSignature(String username) {
    return tamper(expired(username));
  }

  public String badSignature(String username) {
    return tamper(valid(username));
  }

  public String algNone(String username) {
    return encode(header("none")) + "." + encode(claims(username)) + ".";
  }

  public String hs256WithPublicKey(String username) {
    String input = encode(header("HS256")) + "." + encode(claims(username));
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(
          new SecretKeySpec(
              keys.publicPemText().getBytes(StandardCharsets.US_ASCII), "HmacSHA256"));
      return input
          + "."
          + B64.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public String signedByOtherKey(String username) {
    return sign(
        header("RS256"), claims(username), TestKeys.generate().privateKey(), "SHA256withRSA");
  }

  public String rs512(String username) {
    return sign(header("RS512"), claims(username), keys.privateKey(), "SHA512withRSA");
  }

  public String withoutExp(String username) {
    Map<String, Object> c = claims(username);
    c.remove("exp");
    return sign(header("RS256"), c, keys.privateKey(), "SHA256withRSA");
  }

  public String futureIat(String username) {
    Map<String, Object> c = claims(username);
    c.put("iat", now() + 3600);
    return sign(header("RS256"), c, keys.privateKey(), "SHA256withRSA");
  }

  /** Jeton valide sans username : la gateway le laisse passer, le service le refuse (arbitrage). */
  public String withoutUsername() {
    Map<String, Object> c = claims("ignored@exemple.test");
    c.remove("username");
    return sign(header("RS256"), c, keys.privateKey(), "SHA256withRSA");
  }

  private static String sign(
      Map<String, Object> header, Map<String, Object> claims, PrivateKey key, String algorithm) {
    String input = encode(header) + "." + encode(claims);
    try {
      Signature s = Signature.getInstance(algorithm);
      s.initSign(key);
      s.update(input.getBytes(StandardCharsets.US_ASCII));
      return input + "." + B64.encodeToString(s.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String tamper(String token) {
    int dot = token.lastIndexOf('.');
    byte[] sig = Base64.getUrlDecoder().decode(token.substring(dot + 1));
    sig[sig.length / 2] ^= 0x01;
    return token.substring(0, dot + 1) + B64.encodeToString(sig);
  }

  private static String encode(Map<String, Object> part) {
    return B64.encodeToString(json(part).getBytes(StandardCharsets.UTF_8));
  }

  private static String json(Map<String, Object> map) {
    StringBuilder sb = new StringBuilder("{");
    boolean first = true;
    for (Map.Entry<String, Object> e : map.entrySet()) {
      sb.append(first ? "" : ",").append('"').append(e.getKey()).append("\":");
      first = false;
      Object v = e.getValue();
      if (v instanceof Number) {
        sb.append(v);
      } else if (v instanceof List<?> list) {
        sb.append('[');
        for (int i = 0; i < list.size(); i++) {
          sb.append(i == 0 ? "" : ",").append('"').append(list.get(i)).append('"');
        }
        sb.append(']');
      } else {
        sb.append('"').append(v).append('"');
      }
    }
    return sb.append('}').toString();
  }
}
