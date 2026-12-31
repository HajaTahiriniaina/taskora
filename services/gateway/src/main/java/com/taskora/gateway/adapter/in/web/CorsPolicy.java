package com.taskora.gateway.adapter.in.web;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** Politique CORS de l'application mobile (G-ADR-17) : origines admises et valeurs d'en-têtes. */
public final class CorsPolicy {
  static final String EXPOSED_HEADERS = "ETag, Retry-After";
  static final String ALLOWED_METHODS = "GET, HEAD, POST, PUT, PATCH, DELETE";
  static final String ALLOWED_HEADERS =
      "Authorization, Content-Type, Idempotency-Key, If-Match, If-None-Match";

  private final List<String> allowedOrigins;

  /**
   * Politique pour cette liste d'origines.
   *
   * @param allowedOrigins origines admises, comparées exactement
   */
  public CorsPolicy(List<String> allowedOrigins) {
    this.allowedOrigins = List.copyOf(allowedOrigins);
  }

  /**
   * Origine à annoncer : sous {@code /api/}, un seul en-tête {@code Origin}, égal à une origine de
   * la liste.
   *
   * @param rawPath chemin brut de la requête
   * @param origins valeurs de ses en-têtes {@code Origin}
   * @return l'origine admise, ou {@code null} : aucun en-tête CORS, jamais de refus
   */
  @Nullable String allowedOrigin(String rawPath, List<String> origins) {
    if (!GatewayAttributes.isApi(rawPath) || origins.size() != 1) {
      return null;
    }
    String origin = origins.getFirst();
    return allowedOrigins.contains(origin) ? origin : null;
  }
}
