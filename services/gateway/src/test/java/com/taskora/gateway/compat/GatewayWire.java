package com.taskora.gateway.compat;

import com.taskora.gateway.support.RawHttp;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Client HTTP/1.1 sur socket vers la pile jetable : la cible et les en-têtes partent exactement
 * comme écrits. {@link RawHttp#send} ne vise que 127.0.0.1 ; seule sa lecture de réponse sert ici.
 */
final class GatewayWire {
  static final String HOST = "taskora.exemple.test";

  private GatewayWire() {}

  /**
   * Envoie une requête. {@code declaredLength} positif sans corps : seule la tête part (refus 413
   * jugé sur {@code Content-Length}).
   */
  static RawHttp.Response send(
      String base,
      String method,
      String target,
      List<String> headers,
      byte[] body,
      long declaredLength) {
    URI uri = URI.create(base);
    StringBuilder head = new StringBuilder();
    head.append(method).append(' ').append(target).append(" HTTP/1.1\r\nHost: ").append(HOST);
    head.append("\r\n");
    headers.forEach(h -> head.append(h).append("\r\n"));
    long length = body != null ? body.length : declaredLength;
    if (length >= 0) {
      head.append("Content-Length: ").append(length).append("\r\n");
    }
    head.append("Connection: close\r\n\r\n");
    try (Socket socket = new Socket()) {
      int port = uri.getPort() < 0 ? 80 : uri.getPort();
      socket.connect(new InetSocketAddress(uri.getHost(), port), 5_000);
      socket.setSoTimeout(30_000);
      OutputStream out = socket.getOutputStream();
      ByteArrayOutputStream request = new ByteArrayOutputStream();
      request.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
      if (body != null) {
        request.write(body);
      }
      out.write(request.toByteArray());
      out.flush();
      return RawHttp.read(socket.getInputStream(), method);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static RawHttp.Response get(String base, String target, String token) {
    return send(base, "GET", target, bearer(token), null, -1);
  }

  static List<String> bearer(String token) {
    return token == null ? List.of() : List.of("Authorization: Bearer " + token);
  }
}
