package com.taskora.notification.adapter.out.push;

import java.time.Clock;

/** En-tête {@code Authorization} VAPID (RFC 8292), N-ADR-4. */
public final class VapidJwtSigner {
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
    throw new UnsupportedOperationException("BackCodeur");
  }
}
