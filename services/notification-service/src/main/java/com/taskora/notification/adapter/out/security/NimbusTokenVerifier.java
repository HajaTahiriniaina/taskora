package com.taskora.notification.adapter.out.security;

import com.taskora.notification.application.port.out.TokenVerifierPort;
import com.taskora.notification.application.port.out.VerifiedToken;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.util.function.Supplier;

/**
 * Squelette de T1 (BackTesteur) : validation au format Lexik copiée de board-service (B-ADR-2,
 * précédence EXPIRED, INVALID). La clé n'est lue qu'au premier jeton présenté, jamais au démarrage.
 */
public class NimbusTokenVerifier implements TokenVerifierPort {

  /**
   * Crée le vérificateur.
   *
   * @param keySource lecture de la clé publique
   * @param clock horloge
   */
  public NimbusTokenVerifier(Supplier<RSAPublicKey> keySource, Clock clock) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public VerifiedToken verify(String token) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
