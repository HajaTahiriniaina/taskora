package com.taskora.imports.adapter.in.web.security;

import com.taskora.imports.domain.exception.TokenRejection;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import tools.jackson.databind.json.JsonMapper;

/*
 * Copie de LexikAuthenticationEntryPoint de notification-service (N-ADR-11 point 1), I-ADR-9 point
 * 1. Différences : ligne package, imports, et la réponse est envoyée sans attendre le corps.
 */

/**
 * 401 au format Lexik : {"code":401,"message":…}, {@code WWW-Authenticate: Bearer}, {@code
 * Cache-Control: no-cache, private} et {@code Content-Type: application/json} sans charset (A4,
 * TK-1).
 */
public final class LexikAuthenticationEntryPoint implements AuthenticationEntryPoint {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String NO_CACHE = "no-cache, private";

  /** Aucun jeton dans la requête d'une route protégée. */
  @Override
  public void commence(
      HttpServletRequest request,
      HttpServletResponse response,
      AuthenticationException authException)
      throws IOException {
    write(response, TokenRejection.NOT_FOUND.message());
  }

  /**
   * Écrit le 401.
   *
   * @param response réponse
   * @param message message Lexik
   * @throws IOException écriture impossible
   */
  public void write(HttpServletResponse response, String message) throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("code", HttpServletResponse.SC_UNAUTHORIZED);
    body.put("message", message);
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
    // Comme Lexik (JsonResponse), TK-1 : Cache-Control « no-cache, private » (Spring Security ne
    // remplace pas un en-tête déjà posé) et Content-Type sans charset (setCharacterEncoding en
    // ferait ajouter « ;charset=UTF-8 » par Tomcat).
    response.setHeader(HttpHeaders.CACHE_CONTROL, NO_CACHE);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    byte[] json = JSON.writeValueAsBytes(body);
    response.setContentLength(json.length);
    response.getOutputStream().write(json);
    response.flushBuffer();
  }
}
