package com.taskora.gateway.config;

import com.taskora.gateway.domain.routing.Family;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Adresses des services (G-ADR-3).
 *
 * @param services adresse {@code host:port} de chaque service ({@code gateway.services.*})
 */
@ConfigurationProperties("gateway")
public record ServicesProperties(@DefaultValue Map<Family, String> services) {}
