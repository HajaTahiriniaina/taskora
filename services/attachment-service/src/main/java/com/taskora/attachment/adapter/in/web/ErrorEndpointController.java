package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Page d'erreur de conteneur ({@code /error}) : atteinte quand Tomcat ou la sécurité refusent une
 * requête par {@code sendError} (octet nul, {@code ..} au-dessus de la racine, route inconnue).
 * Remplace la page par défaut de Boot : sous {@code /uploads}, la page 404 ou 500 de Symfony ;
 * ailleurs, le JSON {@code {"error":…}} (A-ATT-13 point 1, A4).
 */
@Controller
public class ErrorEndpointController implements ErrorController {

  /**
   * Écrit l'erreur de la zone de l'URI d'origine.
   *
   * @param request requête de l'erreur
   * @param response réponse
   * @throws IOException écriture impossible
   */
  @RequestMapping("/error")
  public void error(HttpServletRequest request, HttpServletResponse response) throws IOException {
    Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
    Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
    int status = code instanceof Integer i ? i : 404;
    String uri = original instanceof String s ? s : "";
    WebErrors.forZone(WebErrors.zoneOf(uri), "HEAD".equals(request.getMethod()), response, status);
  }
}
