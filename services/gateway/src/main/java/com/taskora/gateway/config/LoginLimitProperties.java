package com.taskora.gateway.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Interrupteur E9 (limitation des connexions), inerte en G0 (G-ADR-8) : propriétés liées, aucun
 * filtre.
 *
 * @param enabled interrupteur (faux par défaut)
 * @param maxFailures échecs tolérés dans la fenêtre
 * @param window durée de la fenêtre
 */
@ConfigurationProperties("gateway.login-limit")
public record LoginLimitProperties(boolean enabled, int maxFailures, Duration window) {}
