package com.taskora.notification.adapter.in.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Erreurs JSON {@code {"error": <message>}} avec les en-têtes de {@code JsonResponse} de Symfony :
 * {@code Content-Type: application/json} sans charset et {@code Cache-Control: no-cache, private}.
 */
final class JsonResponses {
  static final String NO_CACHE = "no-cache, private";
  static final String NOT_FOUND = "Ressource introuvable.";
  static final String INTERNAL = "Erreur interne du serveur.";

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private JsonResponses() {}

  static void error(HttpServletResponse response, int status, String message) throws IOException {
    byte[] body = JSON.writeValueAsBytes(Map.of("error", message));
    response.setStatus(status);
    response.setHeader("Cache-Control", NO_CACHE);
    response.setContentType("application/json");
    response.setContentLength(body.length);
    response.getOutputStream().write(body);
    response.flushBuffer();
  }
}
