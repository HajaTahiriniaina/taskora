package com.taskora.notification.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lecture et vérification indépendantes d'un en-tête {@code vapid t=…, k=…} (RFC 8292). */
public record VapidJwt(
    String headerSegment,
    String claimsSegment,
    String header,
    String claims,
    byte[] signature,
    String k) {
  private static final Pattern FORM =
      Pattern.compile(
          "vapid t=([A-Za-z0-9_-]+)\\.([A-Za-z0-9_-]+)\\.([A-Za-z0-9_-]+), k=([A-Za-z0-9_-]+)");

  public static VapidJwt parse(String authorization) {
    Matcher m = FORM.matcher(authorization);
    assertThat(m.matches()).as("forme exacte « vapid t=<JWT>, k=<clé> »").isTrue();
    return new VapidJwt(
        m.group(1),
        m.group(2),
        new String(EcKeys.unb64(m.group(1)), StandardCharsets.UTF_8),
        new String(EcKeys.unb64(m.group(2)), StandardCharsets.UTF_8),
        EcKeys.unb64(m.group(3)),
        m.group(4));
  }

  /** Signature ES256 brute de 64 octets vérifiée avec la clé publique {@code k}. */
  public boolean verifies(String publicKey) {
    try {
      Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
      s.initVerify(EcKeys.publicKey(EcKeys.unb64(publicKey)));
      s.update((headerSegment + "." + claimsSegment).getBytes(StandardCharsets.US_ASCII));
      return signature.length == 64 && s.verify(signature);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
