package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

/**
 * Page d'erreur de conteneur ({@code /error}) : atteinte quand Tomcat ou la sécurité refusent une
 * requête par {@code sendError} (octet nul, {@code ..} au-dessus de la racine, route inconnue).
 * Remplace la page par défaut de Boot : sous {@code /uploads}, la page 404 ou 500 de Symfony ;
 * ailleurs, le JSON {@code {"error":…}} (A-ATT-13 point 1, A4).
 */
@Controller
public class ErrorEndpointController implements ErrorController {

  /**
   * Écrit l'erreur de la zone de l'URI d'origine (GET).
   *
   * @param request requête de l'erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @GetMapping("/error")
  public void errorGet(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    write(request, response);
  }

  /**
   * Écrit l'erreur de la zone de l'URI d'origine (POST).
   *
   * @param request requête de l'erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @PostMapping("/error")
  public void errorPost(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    write(request, response);
  }

  /**
   * Écrit l'erreur de la zone de l'URI d'origine (PUT).
   *
   * @param request requête de l'erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @PutMapping("/error")
  public void errorPut(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    write(request, response);
  }

  /**
   * Écrit l'erreur de la zone de l'URI d'origine (PATCH).
   *
   * @param request requête de l'erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @PatchMapping("/error")
  public void errorPatch(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    write(request, response);
  }

  /**
   * Écrit l'erreur de la zone de l'URI d'origine (DELETE).
   *
   * @param request requête de l'erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @DeleteMapping("/error")
  public void errorDelete(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    write(request, response);
  }

  /**
   * Écrit l'erreur de la zone de l'URI d'origine (HEAD, OPTIONS, TRACE).
   *
   * @param request requête de l'erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @RequestMapping(
      path = "/error",
      method = {RequestMethod.HEAD, RequestMethod.OPTIONS, RequestMethod.TRACE})
  public void errorOther(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    write(request, response);
  }

  private static void write(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
    Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
    int status = code instanceof Integer i ? i : 404;
    String uri = original instanceof String s ? s : "";
    WebErrors.forZone(WebErrors.zoneOf(uri), "HEAD".equals(request.getMethod()), response, status);
  }
}
