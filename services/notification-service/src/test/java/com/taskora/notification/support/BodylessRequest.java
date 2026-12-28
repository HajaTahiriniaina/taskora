package com.taskora.notification.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * Requête écrite sur une socket brute : le corps est annoncé par {@code Content-Length} et aucun de
 * ses octets n'est envoyé. Une réponse ne peut donc venir que si le service n'attend pas le corps.
 */
public final class BodylessRequest {
  public static final String JSON = "application/json";
  public static final String FORM = "application/x-www-form-urlencoded";
  public static final String MULTIPART = "multipart/form-data; boundary=taskora";

  /** Sous la limite multipart par défaut (10 Mio) : un résolveur actif attend le corps. */
  public static final long UNDER_MULTIPART_LIMIT = 5L * 1024 * 1024;

  public static final long HUGE = 2L * 1024 * 1024 * 1024;

  private BodylessRequest() {}

  /** Statut reçu alors qu'aucun octet du corps n'est parti ; 0 si aucune réponse en 10 s. */
  public static int status(int port, String method, String path, String contentType, long length) {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      socket.setSoTimeout(10_000);
      String head =
          method
              + " "
              + path
              + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Type: "
              + contentType
              + "\r\nContent-Length: "
              + length
              + "\r\n\r\n";
      OutputStream out = socket.getOutputStream();
      out.write(head.getBytes(StandardCharsets.US_ASCII));
      out.flush();
      ByteArrayOutputStream line = new ByteArrayOutputStream();
      InputStream in = socket.getInputStream();
      try {
        for (int b = in.read(); b >= 0 && b != '\n'; b = in.read()) {
          line.write(b);
        }
      } catch (SocketTimeoutException e) {
        return 0;
      }
      String status = line.toString(StandardCharsets.US_ASCII);
      return status.isEmpty() ? 0 : Integer.parseInt(status.split(" ")[1]);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
