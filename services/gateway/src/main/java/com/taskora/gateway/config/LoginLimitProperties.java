package com.taskora.gateway.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Réglages E9 (G-ADR-14).
 *
 * @param enabled autorisation de la configuration (faux par défaut) ; la clé {@code
 *     GATEWAY_LOGIN_LIMIT=on} du fichier d'amonts est aussi exigée
 * @param maxFailures échecs tolérés par e-mail dans la fenêtre
 * @param maxFailuresPerIp échecs tolérés par IP, {@code 0} = compteur coupé
 * @param window durée de la fenêtre glissante
 */
@ConfigurationProperties("gateway.login-limit")
public record LoginLimitProperties(
    boolean enabled, int maxFailures, int maxFailuresPerIp, Duration window) {}
