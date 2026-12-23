package com.taskora.gateway.support;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Amont de test sur socket : voit la ligne de requête et les en-têtes tels que la gateway les a
 * écrits (cible brute, casse, ordre) et écrit sa réponse octet par octet, sans que ni un serveur
 * HTTP ni un client ne normalise quoi que ce soit.
 */
public final class RawUpstream implements Closeable {
  /** Requête reçue : cible BRUTE de la ligne de requête et en-têtes dans l'ordre reçu. */
  public record Request(String method, String target, List<String[]> headers) {
    public String header(String name) {
      for (String[] h : headers) {
        if (h[0].equalsIgnoreCase(name)) {
          return h[1];
        }
      }
      return null;
    }

    public List<String> headerNames() {
      return headers.stream().map(h -> h[0].toLowerCase(Locale.ROOT)).toList();
    }
  }

  /** Traite une requête : lit {@code body}, écrit la réponse complète dans {@code out}. */
  @FunctionalInterface
  public interface Handler {
    void handle(Request request, InputStream body, OutputStream out) throws IOException;
  }

  private final ServerSocket server;
  private final Handler handler;
  private final List<Request> requests = new CopyOnWriteArrayList<>();
  private volatile boolean closed;

  public RawUpstream(Handler handler) {
    this.handler = handler;
    try {
      this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    Thread.ofVirtual().name("raw-upstream-accept").start(this::acceptLoop);
  }

  public String hostPort() {
    return "127.0.0.1:" + server.getLocalPort();
  }

  public List<Request> requests() {
    return List.copyOf(requests);
  }

  public void clear() {
    requests.clear();
  }

  private void acceptLoop() {
    while (!closed) {
      try {
        Socket socket = server.accept();
        Thread.ofVirtual().start(() -> serve(socket));
      } catch (IOException e) {
        return;
      }
    }
  }

  private void serve(Socket socket) {
    try (socket) {
      InputStream in = new java.io.BufferedInputStream(socket.getInputStream(), 65_536);
      OutputStream out = new java.io.BufferedOutputStream(socket.getOutputStream(), 65_536);
      while (true) {
        String requestLine = RawHttp.readLine(in);
        if (requestLine == null) {
          return;
        }
        String[] parts = requestLine.split(" ", 3);
        List<String[]> headers = new ArrayList<>();
        String line;
        while ((line = RawHttp.readLine(in)) != null && !line.isEmpty()) {
          int colon = line.indexOf(':');
          headers.add(new String[] {line.substring(0, colon), line.substring(colon + 1).strip()});
        }
        Request request = new Request(parts[0], parts[1], headers);
        requests.add(request);
        InputStream body = bodyOf(request, in);
        handler.handle(request, body, out);
        out.flush();
        body.transferTo(OutputStream.nullOutputStream());
      }
    } catch (IOException ignored) {
      // connexion fermée par le client ou par la gateway : fin normale
    }
  }

  private static InputStream bodyOf(Request request, InputStream in) throws IOException {
    String length = request.header("Content-Length");
    if (length != null) {
      return limited(in, Long.parseLong(length));
    }
    String te = request.header("Transfer-Encoding");
    if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
      return new ChunkedInputStream(in);
    }
    return InputStream.nullInputStream();
  }

  private static InputStream limited(InputStream in, long length) {
    return new InputStream() {
      private long left = length;

      @Override
      public int read() throws IOException {
        if (left <= 0) {
          return -1;
        }
        int b = in.read();
        if (b >= 0) {
          left--;
        }
        return b;
      }

      @Override
      public int read(byte[] buf, int off, int len) throws IOException {
        if (left <= 0) {
          return -1;
        }
        int n = in.read(buf, off, (int) Math.min(len, left));
        if (n > 0) {
          left -= n;
        }
        return n;
      }
    };
  }

  /** Décodeur de corps « chunked » (requêtes de la gateway sans Content-Length). */
  private static final class ChunkedInputStream extends InputStream {
    private final InputStream in;
    private long left;
    private boolean done;

    ChunkedInputStream(InputStream in) {
      this.in = in;
    }

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      int n = read(one, 0, 1);
      return n < 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] buf, int off, int len) throws IOException {
      if (done) {
        return -1;
      }
      if (left == 0) {
        String size = RawHttp.readLine(in);
        if (size == null) {
          throw new IOException("corps chunked coupé avant le bloc final");
        }
        left = Long.parseLong(size.split(";")[0].strip(), 16);
        if (left == 0) {
          while (true) {
            String trailer = RawHttp.readLine(in);
            if (trailer == null || trailer.isEmpty()) {
              break;
            }
          }
          done = true;
          return -1;
        }
      }
      int n = in.read(buf, off, (int) Math.min(len, left));
      if (n > 0) {
        left -= n;
        if (left == 0) {
          RawHttp.readLine(in);
        }
      }
      return n;
    }
  }

  /** Écrit une réponse avec Content-Length (aucun Content-Length si {@code body} est null). */
  public static void respond(
      OutputStream out, int status, String reason, List<String> headerLines, byte[] body)
      throws IOException {
    StringBuilder sb = new StringBuilder("HTTP/1.1 ").append(status).append(' ').append(reason);
    sb.append("\r\n");
    for (String h : headerLines) {
      sb.append(h).append("\r\n");
    }
    if (body != null) {
      sb.append("Content-Length: ").append(body.length).append("\r\n");
    }
    sb.append("\r\n");
    out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
    if (body != null) {
      out.write(body);
    }
    out.flush();
  }

  @Override
  public void close() {
    closed = true;
    try {
      server.close();
    } catch (IOException ignored) {
      // rien à faire
    }
  }
}
