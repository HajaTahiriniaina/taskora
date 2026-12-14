package com.taskora.attachment.adapter.in.web;

import com.taskora.attachment.application.port.in.AttachmentContent;
import com.taskora.attachment.application.port.out.ObjectStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Réponse de {@code GET|HEAD /api/attachments/{id}/content} (A-ATT-14 point 4) : en-têtes fixes,
 * {@code Content-Length} = taille en base, octets lus par blocs de 64 Kio (jamais l'objet entier en
 * mémoire). Un écart de taille entre la base et le stockage ferme la connexion (AF-T1-12) ; la
 * coupure du client ou une erreur de lecture après les en-têtes abandonnent le flux sans exception.
 */
public final class ContentResponder {
  private static final Logger LOG = LoggerFactory.getLogger(ContentResponder.class);
  private static final int BUFFER = 64 * 1024;

  /**
   * Écrit la réponse.
   *
   * @param response réponse
   * @param content contenu (le flux est nul pour {@code HEAD})
   * @throws IOException échec de validation de la réponse
   */
  public void respond(HttpServletResponse response, AttachmentContent content) throws IOException {
    response.setStatus(200);
    response.setHeader("Cache-Control", "max-age=3600, private");
    response.setContentType("application/octet-stream");
    response.setHeader("X-Content-Type-Options", "nosniff");
    response.setContentLengthLong(content.declaredSize());
    ObjectStream stream = content.stream();
    boolean mismatch = stream != null && stream.size() != content.declaredSize();
    if (mismatch) {
      response.setHeader("Connection", "close");
      LOG.warn("content size mismatch attachmentId={}", content.attachmentId());
    }
    response.flushBuffer();
    if (stream == null) {
      return;
    }
    if (mismatch && stream.size() > content.declaredSize()) {
      // Objet plus grand que la base : en-têtes puis aucun octet (comportement de Symfony).
      stream.abort();
      return;
    }
    copy(response.getOutputStream(), stream);
  }

  private static void copy(ServletOutputStream out, ObjectStream stream) {
    InputStream in = stream.body();
    byte[] buffer = new byte[BUFFER];
    while (true) {
      int read;
      try {
        read = in.read(buffer);
      } catch (IOException | RuntimeException e) {
        LOG.warn("operation=read keyCount=1 errorCode={}", e.getClass().getSimpleName());
        stream.abort();
        return;
      }
      if (read < 0) {
        return;
      }
      try {
        out.write(buffer, 0, read);
      } catch (IOException e) {
        LOG.debug("client aborted content download");
        stream.abort();
        return;
      }
    }
  }
}
