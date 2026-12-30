package com.taskora.gateway.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * CORS de l'application mobile (G-ADR-17).
 *
 * @param allowedOrigins origines admises, comparées exactement
 */
@ConfigurationProperties("gateway.cors")
public record CorsProperties(@DefaultValue List<String> allowedOrigins) {}
