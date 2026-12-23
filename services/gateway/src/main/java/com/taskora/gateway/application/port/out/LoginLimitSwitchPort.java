package com.taskora.gateway.application.port.out;

/**
 * Seconde condition de la limite E9 (G-ADR-14) : clé {@code GATEWAY_LOGIN_LIMIT} du fichier
 * d'amonts (variable {@code $gateway_login_limit}), lue à chaud. La première est l'autorisation de
 * la configuration ({@code gateway.login-limit.enabled}).
 */
public interface LoginLimitSwitchPort {

  /**
   * État de la clé du fichier.
   *
   * @return vrai seulement si la dernière valeur valide est {@code on}
   */
  boolean isOn();
}
