package com.taskora.gateway.support;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Amont brut qui note, pour chaque requête reçue, si elle s'est TERMINÉE (longueur annoncée
 * atteinte, bloc final reçu, ou aucun corps annoncé) ou si la connexion s'est arrêtée avant. Il
 * peut aussi couper la connexion à des moments choisis (SC-GW-016, 017, 021, 024).
 */
public final class RecordingUpstream implements Closeable {
  /** Comportement appliqué aux requêtes suivantes. */
  public enum Mode {
    /** 200 après la fin de la requête ; la connexion reste ouverte. */
    RESPOND,
    /** 200 puis fermeture, sans « Connection: close » (connexion inactive fermée par l'amont). */
    RESPOND_THEN_CLOSE,
    /** Lit toute la requête puis ferme proprement (FIN), sans répondre. */
    CLOSE_AFTER_REQUEST,
    /** Lit toute la requête puis coupe brutalement (RST), sans répondre. */
    RESET_AFTER_REQUEST,
    /** Coupe brutalement dès les en-têtes, sans répondre. */
    RESET_AFTER_HEADERS,
    /** Réponse de 100 Mio. */
    HUGE_RESPONSE
  }

  /** Une requête vue par l'amont. */
  public static final class Exchange {
    private final int connection;
    private final String method;
    private final String target;
    private final Map<String, String> headers;
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private volatile boolean complete;
    private volatile boolean over;

    private Exchange(int connection, String method, String target, Map<String, String> headers) {
      this.connection = connection;
      this.method = method;
      this.target = target;
      this.headers = headers;
    }

    public int connection() {
      return connection;
    }

    public String method() {
      return method;
    }

    public String target() {
      return target;
    }

    public Map<String, String> headers() {
      return headers;
    }

    public byte[] body() {
      synchronized (body) {
        return body.toByteArray();
      }
    }

    /** La requête a été reçue en entier : l'amont l'aurait exécutée. */
    public boolean complete() {
      return complete;
    }

    /** Plus rien ne viendra : requête complète, ou connexion arrêtée avant la fin. */
    public boolean over() {
      return over;
    }

    @Override
    public String toString() {
      return method + " " + target + (complete ? " complète " : " coupée ") + headers;
    }
  }

  private static final long HUGE = 100L * 1024 * 1024;

  private final ServerSocket server;
  private final List<Exchange> exchanges = new CopyOnWriteArrayList<>();
  private final AtomicInteger connections = new AtomicInteger();
  private final AtomicInteger open = new AtomicInteger();
  private volatile Mode mode = Mode.RESPOND;
  private volatile int status = 200;
  private volatile boolean closed;

  public RecordingUpstream() {
    try {
      this.server = new ServerSocket(0, 200, InetAddress.getLoopbackAddress());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    Thread.ofVirtual().start(this::acceptLoop);
  }

  public String hostPort() {
    return "127.0.0.1:" + server.getLocalPort();
  }

  /** Les cinq services de la fixture vers cet amont. */
  public Map<String, String> allServices() {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, hostPort()));
    return m;
  }

  public void mode(Mode next) {
    this.mode = next;
  }

  /** Statut des réponses courtes suivantes (200 par défaut). */
  public void status(int next) {
    this.status = next;
  }

  public List<Exchange> exchanges() {
    return List.copyOf(exchanges);
  }

  public int openConnections() {
    return open.get();
  }

  public void reset() {
    exchanges.clear();
    mode = Mode.RESPOND;
    status = 200;
  }

  private void acceptLoop() {
    while (!closed) {
      try {
        Socket socket = server.accept();
        int id = connections.incrementAndGet();
        open.incrementAndGet();
        Thread.ofVirtual().start(() -> serve(socket, id));
      } catch (IOException e) {
        return;
      }
    }
  }

  private void serve(Socket socket, int id) {
    Exchange current = null;
    try (socket) {
      InputStream in = new BufferedInputStream(socket.getInputStream(), 65_536);
      OutputStream out = socket.getOutputStream();
      while (true) {
        String requestLine = RawHttp.readLine(in);
        if (requestLine == null) {
          return;
        }
        String[] parts = requestLine.split(" ", 3);
        Map<String, String> headers = new LinkedHashMap<>();
        String line;
        while ((line = RawHttp.readLine(in)) != null && !line.isEmpty()) {
          int colon = line.indexOf(':');
          headers.merge(
              line.substring(0, colon).toLowerCase(Locale.ROOT),
              line.substring(colon + 1).strip(),
              (a, b) -> a + "," + b);
        }
        if (line == null) {
          return;
        }
        current = new Exchange(id, parts[0], parts[1], headers);
        exchanges.add(current);
        Mode applied = mode;
        if (applied == Mode.RESET_AFTER_HEADERS) {
          socket.setSoLinger(true, 0);
          return;
        }
        if (!readBody(current, in)) {
          return;
        }
        current.complete = true;
        current.over = true;
        switch (applied) {
          case CLOSE_AFTER_REQUEST -> {
            return;
          }
          case RESET_AFTER_REQUEST -> {
            socket.setSoLinger(true, 0);
            return;
          }
          case HUGE_RESPONSE -> {
            current.over = false;
            out.write(head(200, HUGE));
            byte[] block = new byte[65_536];
            for (long sent = 0; sent < HUGE; sent += block.length) {
              out.write(block);
            }
            current.over = true;
          }
          default -> {
            out.write(head(status, 2));
            out.write("ok".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            if (applied == Mode.RESPOND_THEN_CLOSE) {
              return;
            }
          }
        }
      }
    } catch (IOException | NumberFormatException ignored) {
      // connexion coupée ou cadrage invalide : la requête reste incomplète
    } finally {
      if (current != null) {
        current.over = true;
      }
      open.decrementAndGet();
    }
  }

  private static byte[] head(int status, long length) {
    return ("HTTP/1.1 "
            + status
            + " Test\r\nContent-Type: text/plain\r\nContent-Length: "
            + length
            + "\r\n\r\n")
        .getBytes(StandardCharsets.ISO_8859_1);
  }

  private static boolean readBody(Exchange exchange, InputStream in) throws IOException {
    String te = exchange.headers.get("transfer-encoding");
    if (te != null && te.toLowerCase(Locale.ROOT).contains("chunked")) {
      while (true) {
        String size = RawHttp.readLine(in);
        if (size == null) {
          return false;
        }
        long n = Long.parseLong(size.split(";")[0].strip(), 16);
        if (n == 0) {
          String trailer;
          while ((trailer = RawHttp.readLine(in)) != null && !trailer.isEmpty()) {
            // en-têtes de fin ignorés
          }
          return trailer != null;
        }
        if (!copy(exchange, in, n) || RawHttp.readLine(in) == null) {
          return false;
        }
      }
    }
    String length = exchange.headers.get("content-length");
    return length == null || copy(exchange, in, Long.parseLong(length));
  }

  private static boolean copy(Exchange exchange, InputStream in, long length) throws IOException {
    byte[] buf = new byte[65_536];
    long left = length;
    while (left > 0) {
      int n = in.read(buf, 0, (int) Math.min(buf.length, left));
      if (n < 0) {
        return false;
      }
      synchronized (exchange.body) {
        exchange.body.write(buf, 0, n);
      }
      left -= n;
    }
    return true;
  }

  /** Copie de la liste, pour les messages d'échec. */
  public List<String> describe() {
    return new ArrayList<>(exchanges.stream().map(Exchange::toString).toList());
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
