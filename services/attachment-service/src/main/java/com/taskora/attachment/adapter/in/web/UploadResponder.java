package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.UploadDelivery;
import com.taskora.attachment.domain.model.SymfonyCacheControl;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Traduit le résultat de {@code DeliverUploadUseCase} en réponse HTTP (A-ATT-13 point 5). */
public final class UploadResponder {
  private final LocalFileResponder files = new LocalFileResponder();

  /**
   * Écrit la réponse.
   *
   * @param request requête ({@code GET} ou {@code HEAD})
   * @param response réponse
   * @param delivery décision du cas d'utilisation
   * @throws IOException écriture impossible
   */
  public void respond(
      HttpServletRequest request, HttpServletResponse response, UploadDelivery delivery)
      throws IOException {
    boolean head = "HEAD".equals(request.getMethod());
    switch (delivery) {
      case UploadDelivery.Redirect r -> redirect(response, r, head);
      case UploadDelivery.LocalFile f ->
          files.send(
              request,
              response,
              f.path(),
              f.contentType(),
              f.contentDisposition(),
              f.cacheControl());
      case UploadDelivery.NotFound n -> WebErrors.html(response, 404, head);
      case UploadDelivery.BadRequest b -> WebErrors.html(response, 400, head);
      case UploadDelivery.ServerError s -> WebErrors.html(response, 500, head);
    }
  }

  private static void redirect(
      HttpServletResponse response, UploadDelivery.Redirect redirect, boolean head)
      throws IOException {
    String location = redirect.location().toString();
    byte[] body = RedirectBody.render(location).getBytes(StandardCharsets.UTF_8);
    response.setStatus(redirect.status());
    response.setHeader("Cache-Control", SymfonyCacheControl.render(redirect.cacheControl()));
    response.setHeader("Location", location);
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setContentType("text/html; charset=utf-8");
    response.setContentLength(body.length);
    if (!head) {
      response.getOutputStream().write(body);
    }
    response.flushBuffer();
  }
}
