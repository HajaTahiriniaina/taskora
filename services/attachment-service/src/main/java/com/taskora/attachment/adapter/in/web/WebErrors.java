package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Réponses d'erreur de l'API : pages HTML de Symfony pour {@code /uploads} (A-ATT-13 point 5) et
 * corps JSON {@code {"error":…}} pour {@code /api} (A4), avec {@code Cache-Control: no-cache,
 * private} dans les deux cas.
 */
public final class WebErrors {
  /** Message 404 JSON du contrat. */
  public static final String NOT_FOUND = "Ressource introuvable.";

  /** Message 500 JSON du contrat. */
  public static final String INTERNAL = "Erreur interne du serveur.";

  private static final String PAGE = HtmlTemplates.load("/web/error.html.tmpl");
  private static final String NO_CACHE = "no-cache, private";

  /** Zone d'une requête, d'après son URI brute. */
  public enum Zone {
    /** {@code /uploads/**} : pages HTML. */
    UPLOADS,
    /** {@code /api/**} : JSON. */
    API,
    /** Tout le reste : JSON. */
    OTHER
  }

  private WebErrors() {}

  /**
   * Zone d'une URI brute.
   *
   * @param uri {@code getRequestURI()}
   * @return zone
   */
  public static Zone zoneOf(String uri) {
    if ("/uploads".equals(uri) || uri.startsWith("/uploads/")) {
      return Zone.UPLOADS;
    }
    if ("/api".equals(uri) || uri.startsWith("/api/")) {
      return Zone.API;
    }
    return Zone.OTHER;
  }

  /**
   * Page d'erreur HTML (400, 404 ou 500) ; {@code HEAD} sans corps.
   *
   * @param response réponse
   * @param status statut
   * @param head vrai pour {@code HEAD}
   * @throws IOException écriture impossible
   */
  public static void html(HttpServletResponse response, int status, boolean head)
      throws IOException {
    byte[] body = page(status);
    response.setStatus(status);
    response.setHeader("Cache-Control", NO_CACHE);
    response.setContentType("text/html; charset=UTF-8");
    response.setContentLength(body.length);
    if (!head) {
      response.getOutputStream().write(body);
    }
    response.flushBuffer();
  }

  /**
   * Corps de la page d'erreur HTML de Symfony.
   *
   * @param status 400, 404 ou 500
   * @return octets UTF-8 de la page
   */
  public static byte[] page(int status) {
    return PAGE.replace("{status}", Integer.toString(status))
        .replace("{label}", label(status))
        .getBytes(StandardCharsets.UTF_8);
  }

  /**
   * Corps JSON {@code {"error":message}} encodé comme {@code JsonResponse} de Symfony.
   *
   * @param message message exact du contrat
   * @return octets UTF-8
   */
  public static byte[] jsonBody(String message) {
    return JsonResponseBody.encode(Map.of("error", message));
  }

  /**
   * Erreur JSON {@code {"error":message}}.
   *
   * @param response réponse
   * @param status statut
   * @param message message exact du contrat
   * @throws IOException écriture impossible
   */
  public static void json(HttpServletResponse response, int status, String message)
      throws IOException {
    byte[] body = jsonBody(message);
    response.setStatus(status);
    response.setHeader("Cache-Control", NO_CACHE);
    response.setContentType("application/json");
    response.setContentLength(body.length);
    response.getOutputStream().write(body);
    response.flushBuffer();
  }

  /**
   * 401 au format Lexik : {@code {"code":401,"message":message}} et {@code WWW-Authenticate:
   * Bearer}.
   *
   * @param response réponse
   * @param message message Lexik
   * @throws IOException écriture impossible
   */
  public static void unauthorized(HttpServletResponse response, String message) throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("code", HttpServletResponse.SC_UNAUTHORIZED);
    body.put("message", message);
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    response.setHeader("WWW-Authenticate", "Bearer");
    response.setHeader("Cache-Control", NO_CACHE);
    response.setContentType("application/json");
    response.getOutputStream().write(JsonResponseBody.encode(body));
  }

  /**
   * Erreur d'une zone : 4xx devient le 404 de la zone, 5xx le 500 de la zone.
   *
   * @param request requête (URI brute, méthode)
   * @param response réponse non validée
   * @param status statut d'origine
   * @throws IOException écriture impossible
   */
  public static void forZone(HttpServletRequest request, HttpServletResponse response, int status)
      throws IOException {
    forZone(zoneOf(request.getRequestURI()), "HEAD".equals(request.getMethod()), response, status);
  }

  /**
   * Erreur d'une zone connue.
   *
   * @param zone zone
   * @param head vrai pour {@code HEAD}
   * @param response réponse non validée
   * @param status statut d'origine
   * @throws IOException écriture impossible
   */
  public static void forZone(Zone zone, boolean head, HttpServletResponse response, int status)
      throws IOException {
    boolean server = status >= 500;
    if (zone == Zone.UPLOADS) {
      html(response, server ? 500 : 404, head);
    } else if (server) {
      json(response, 500, INTERNAL);
    } else {
      json(response, 404, NOT_FOUND);
    }
  }

  private static String label(int status) {
    return switch (status) {
      case 400 -> "Bad Request";
      case 404 -> "Not Found";
      default -> "Internal Server Error";
    };
  }
}
