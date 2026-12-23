package com.taskora.gateway.application.port.in;

import com.taskora.gateway.domain.loginlimit.LoginLimiter.Decision;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Cas d'utilisation : limiter les tentatives de connexion (E9, G-ADR-14). */
public interface LoginLimitUseCase {

  /**
   * État de la limite, lu à chaque requête.
   *
   * @return vrai si la configuration l'autorise et si l'interrupteur est sur {@code on}
   */
  boolean active();

  /**
   * Demande une place pour une tentative.
   *
   * @param email e-mail tel que reçu, ou null s'il est illisible (compteur commun)
   * @param ip adresse du client vue par nginx
   * @return la décision
   */
  Decision tryAcquire(@Nullable String email, String ip);
}
