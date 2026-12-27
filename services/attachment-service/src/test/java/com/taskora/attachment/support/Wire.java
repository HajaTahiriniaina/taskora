package com.taskora.attachment.support;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Requête HTTP sur socket brute, dont le test choisit ce qui est réellement envoyé : un corps
 * annoncé puis retenu prouve que la réponse n'a pas eu besoin de la suite (SC-IMPORT-053).
 */
public final class Wire implements AutoCloseable {

  /** Réponse ; {@code status} vaut {@code -1} si rien n'est venu dans le délai. */
  public record Answer(int status, String body) {
    public tools.jackson.databind.JsonNode json() {
      return PhpOracle.JSON.readTree(body);
    }
  }

  private final Socket socket = new Socket();
  private final OutputStream out;
  private final boolean chunked;
  private final AtomicLong sent = new AtomicLong();

  /**
   * Ouvre la connexion et envoie la ligne de requête et les en-têtes.
   *
   * @param length longueur annoncée, ou {@code -1} pour un codage par blocs
   */
  public Wire(int port, String method, String target, Map<String, String> headers, long length) {
    try {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      out = socket.getOutputStream();
      chunked = length < 0;
      StringBuilder head =
          new StringBuilder(
              method + " " + target + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\n");
      headers.forEach((k, v) -> head.append(k).append(": ").append(v).append("\r\n"));
      head.append(chunked ? "Transfer-Encoding: chunked" : "Content-Length: " + length);
      head.append("\r\n\r\n");
      out.write(head.toString().getBytes(StandardCharsets.UTF_8));
      out.flush();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Envoie une partie du corps ; faux si le service a déjà fermé. */
  public boolean send(byte[] data, int off, int len) {
    if (len == 0) {
      return true;
    }
    try {
      if (chunked) {
        out.write((Integer.toHexString(len) + "\r\n").getBytes(StandardCharsets.US_ASCII));
      }
      out.write(data, off, len);
      if (chunked) {
        out.write('\r');
        out.write('\n');
      }
      out.flush();
      sent.addAndGet(len);
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  public boolean send(byte[] data) {
    return send(data, 0, data.length);
  }

  /** Termine un corps codé par blocs. */
  public void end() {
    if (chunked) {
      try {
        out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
      } catch (IOException ignored) {
        // le service a déjà répondu et fermé
      }
    }
  }

  /** Octets de corps remis à la socket. */
  public long sent() {
    return sent.get();
  }

  public Answer answer(Duration wait) {
    try {
      socket.setSoTimeout(Math.toIntExact(wait.toMillis()));
      InputStream in = new BufferedInputStream(socket.getInputStream());
      String status = line(in);
      if (status.isEmpty()) {
        return new Answer(-1, "");
      }
      Map<String, String> headers = new LinkedHashMap<>();
      for (String h = line(in); !h.isEmpty(); h = line(in)) {
        int colon = h.indexOf(':');
        headers.put(
            h.substring(0, colon).strip().toLowerCase(Locale.ROOT), h.substring(colon + 1).strip());
      }
      ByteArrayOutputStream body = new ByteArrayOutputStream();
      if ("chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
        for (String size = line(in); !size.isEmpty(); size = line(in)) {
          int n = Integer.parseInt(size.split(";")[0].strip(), 16);
          if (n == 0) {
            break;
          }
          body.write(in.readNBytes(n));
          line(in);
        }
      } else if (headers.containsKey("content-length")) {
        body.write(in.readNBytes(Integer.parseInt(headers.get("content-length"))));
      } else {
        in.transferTo(body);
      }
      return new Answer(
          Integer.parseInt(status.split(" ")[1]), body.toString(StandardCharsets.UTF_8));
    } catch (SocketTimeoutException e) {
      return new Answer(-1, "");
    } catch (IOException e) {
      return new Answer(-1, "");
    }
  }

  private static String line(InputStream in) throws IOException {
    ByteArrayOutputStream line = new ByteArrayOutputStream();
    for (int b = in.read(); b >= 0 && b != '\n'; b = in.read()) {
      if (b != '\r') {
        line.write(b);
      }
    }
    return line.toString(StandardCharsets.UTF_8);
  }

  @Override
  public void close() {
    try {
      socket.close();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
