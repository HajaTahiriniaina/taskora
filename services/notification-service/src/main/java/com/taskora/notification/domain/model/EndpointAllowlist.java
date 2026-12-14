package com.taskora.notification.domain.model;

/** Liste blanche anti-SSRF des services push (N-ADR-5). Aucune configuration. */
public final class EndpointAllowlist {

  private EndpointAllowlist() {}

  /**
   * Endpoint autorisé : règle de {@code PushSender::isAllowedEndpoint}, borne de 2 000 octets et
   * exigences plus strictes de N-ADR-5.
   *
   * @param endpoint endpoint
   * @return vrai si autorisé
   */
  public static boolean isAllowed(String endpoint) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
