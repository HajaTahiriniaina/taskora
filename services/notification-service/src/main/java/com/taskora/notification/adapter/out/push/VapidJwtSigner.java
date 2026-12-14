package com.taskora.notification.adapter.out.push;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.time.Clock;
import java.util.Base64;

/** En-tête {@code Authorization} VAPID (RFC 8292), N-ADR-4. */
public final class VapidJwtSigner {
  static final String ALGORITHM = "SHA256withECDSAinP1363Format";

  /** {@code exp = time() + 43200}, comme {@code minishlink/web-push}. */
  private static final long LIFETIME_SECONDS = 43_200;

  private static final String HEADER = "{\"typ\":\"JWT\",\"alg\":\"ES256\"}";
  private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();

  private final VapidKeys keys;
  private final String subject;
  private final Clock clock;

  /**
   * Crée le signataire.
   *
   * @param keys paire VAPID
   * @param subject {@code sub}
   * @param clock horloge injectée
   */
  public VapidJwtSigner(VapidKeys keys, String subject, Clock clock) {
    this.keys = keys;
    this.subject = subject;
    this.clock = clock;
  }

  /**
   * {@code vapid t=<JWT>, k=<clé publique>} pour un endpoint.
   *
   * @param endpoint endpoint
   * @return valeur de l'en-tête
   */
  public String authorization(String endpoint) {
    URI uri = URI.create(endpoint);
    // Schéma et hôte tels qu'écrits, sans port ni chemin (comme parse_url).
    String audience = uri.getScheme() + "://" + uri.getHost();
    long expiry = clock.instant().getEpochSecond() + LIFETIME_SECONDS;
    String claims =
        "{\"aud\":" + quote(audience) + ",\"exp\":" + expiry + ",\"sub\":" + quote(subject) + "}";
    String content = encode(HEADER) + "." + encode(claims);
    return "vapid t="
        + content
        + "."
        + BASE64URL.encodeToString(sign(content))
        + ", k="
        + BASE64URL.encodeToString(P256.raw(keys.publicPoint()));
  }

  private byte[] sign(String content) {
    try {
      Signature signature = Signature.getInstance(ALGORITHM);
      signature.initSign(keys.privateKey());
      signature.update(content.getBytes(StandardCharsets.US_ASCII));
      return signature.sign();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("ES256 indisponible.", e);
    }
  }

  private static String encode(String json) {
    return BASE64URL.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  /** Chaîne JSON d'un texte ASCII imprimable, {@code /} non échappé. */
  private static String quote(String text) {
    return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
  }
}
