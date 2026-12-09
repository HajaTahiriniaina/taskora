package com.taskora.attachment.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;

/**
 * Requête refusée par le pare-feu de Spring Security : même réponse qu'une route inexistante de la
 * zone (404 HTML sous {@code /uploads}, 404 JSON sous {@code /api}), sans détail du refus.
 */
public final class ZoneRequestRejectedHandler implements RequestRejectedHandler {

  @Override
  public void handle(
      HttpServletRequest request, HttpServletResponse response, RequestRejectedException e)
      throws IOException {
    WebErrors.forZone(request, response, 404);
  }
}
