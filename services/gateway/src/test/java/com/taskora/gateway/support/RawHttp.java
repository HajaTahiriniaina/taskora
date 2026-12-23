package com.taskora.gateway.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Client HTTP/1.1 minimal sur socket : la cible de requête et les en-têtes partent EXACTEMENT comme
 * écrits (%2F, //, .., crochets, casse des en-têtes, doublons), ce que les clients HTTP du JDK
 * normalisent ou refusent.
 */
public final class RawHttp {
  private RawHttp() {}

  /** Réponse lue jusqu'à la fermeture de la connexion. */
  public record Response(int status, List<String[]> headers, byte[] body) {
    public String header(String name) {
      for (String[] h : headers) {
        if (h[0].equalsIgnoreCase(name)) {
          return h[1];
        }
      }
      return null;
    }

    public List<String> headers(String name) {
      List<String> values = new ArrayList<>();
      for (String[] h : headers) {
        if (h[0].equalsIgnoreCase(name)) {
          values.add(h[1]);
        }
      }
      return values;
    }

    public boolean hasHeader(String name) {
      return header(name) != null;
    }

    public String bodyText() {
      return new String(body, StandardCharsets.UTF_8);
    }
  }

  /** Requête sans corps. {@code headerLines} : lignes « Nom: valeur » écrites telles quelles. */
  public static Response send(int port, String method, String target, String... headerLines) {
    return send(port, method, target, null, headerLines);
  }

  public static Response send(
      int port, String method, String target, byte[] body, String... headerLines) {
    TestPorts.requireTestPort(port);
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(30_000);
      OutputStream out = socket.getOutputStream();
      out.write(head(method, target, port, body == null ? -1 : body.length, headerLines));
      if (body != null) {
        out.write(body);
      }
      out.flush();
      return read(socket.getInputStream(), method);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Tête de requête ; Host par défaut « taskora.test:port » sauf si l'appelant en fournit un. */
  public static byte[] head(
      String method, String target, int port, long contentLength, String... headerLines) {
    TestPorts.requireTestPort(port);
    StringBuilder sb = new StringBuilder();
    sb.append(method).append(' ').append(target).append(" HTTP/1.1\r\n");
    boolean hasHost = false;
    for (String line : headerLines) {
      hasHost |= line.toLowerCase(Locale.ROOT).startsWith("host:");
    }
    if (!hasHost) {
      sb.append("Host: taskora.test:").append(port).append("\r\n");
    }
    for (String line : headerLines) {
      sb.append(line).append("\r\n");
    }
    if (contentLength >= 0) {
      sb.append("Content-Length: ").append(contentLength).append("\r\n");
    }
    sb.append("Connection: close\r\n\r\n");
    return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
  }

  /**
   * Lit une réponse complète (Content-Length, chunked ou jusqu'à EOF ; HEAD, 204, 304 sans corps).
   */
  public static Response read(InputStream in, String method) throws IOException {
    String statusLine = readLine(in);
    if (statusLine == null) {
      throw new IOException("connexion fermée sans réponse");
    }
    int status = Integer.parseInt(statusLine.split(" ", 3)[1]);
    List<String[]> headers = new ArrayList<>();
    String line;
    while ((line = readLine(in)) != null && !line.isEmpty()) {
      int colon = line.indexOf(':');
      headers.add(new String[] {line.substring(0, colon), line.substring(colon + 1).strip()});
    }
    Response probe = new Response(status, headers, new byte[0]);
    byte[] body;
    if ("HEAD".equals(method) || status == 204 || status == 304 || status / 100 == 1) {
      body = new byte[0];
    } else if (probe.header("Transfer-Encoding") != null
        && probe.header("Transfer-Encoding").toLowerCase(Locale.ROOT).contains("chunked")) {
      body = readChunked(in);
    } else if (probe.header("Content-Length") != null) {
      body = in.readNBytes(Integer.parseInt(probe.header("Content-Length")));
    } else {
      body = in.readAllBytes();
    }
    return new Response(status, headers, body);
  }

  private static byte[] readChunked(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    while (true) {
      String size = readLine(in);
      int n = Integer.parseInt(size.split(";")[0].strip(), 16);
      if (n == 0) {
        while (true) {
          String trailer = readLine(in);
          if (trailer == null || trailer.isEmpty()) {
            return out.toByteArray();
          }
        }
      }
      out.write(in.readNBytes(n));
      readLine(in);
    }
  }

  public static String readLine(InputStream in) throws IOException {
    ByteArrayOutputStream line = new ByteArrayOutputStream();
    int b;
    while ((b = in.read()) != -1) {
      if (b == '\n') {
        break;
      }
      line.write(b);
    }
    if (b == -1 && line.size() == 0) {
      return null;
    }
    byte[] bytes = line.toByteArray();
    int len = bytes.length > 0 && bytes[bytes.length - 1] == '\r' ? bytes.length - 1 : bytes.length;
    return new String(bytes, 0, len, StandardCharsets.ISO_8859_1);
  }
}
