package com.taskora.imports.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * board-service simulé sur une socket brute : compte les connexions, garde les requêtes telles que
 * reçues et permet de perdre la réponse (coupure avant ou pendant), de répondre n'importe quel
 * statut ou de retenir la réponse.
 */
public final class FakeBoard implements AutoCloseable {

  /** Requête reçue ; noms d'en-têtes en minuscules. */
  public record Received(String method, String path, Map<String, String> headers, byte[] body) {
    public @Nullable String header(String name) {
      return headers.get(name.toLowerCase(Locale.ROOT));
    }

    public String text() {
      return new String(body, StandardCharsets.UTF_8);
    }
  }

  /** Comportement d'une réponse. */
  public record Reply(
      int status,
      String body,
      boolean cutBefore,
      boolean cutDuring,
      @Nullable CountDownLatch hold,
      Duration latency) {
    public static Reply of(int status, String body) {
      return new Reply(status, body, false, false, null, Duration.ZERO);
    }

    public static Reply created(long boardId, int cardLinks) {
      return of(201, result(boardId, cardLinks));
    }

    public static Reply error(int status) {
      return of(status, "{\"error\":\"erreur simulée de board\"}");
    }

    /** La requête est lue en entier, puis la connexion est fermée sans réponse. */
    public static Reply cut() {
      return new Reply(0, "", true, false, null, Duration.ZERO);
    }

    /** En-têtes puis corps tronqué. */
    public static Reply truncated() {
      return new Reply(201, result(77, 3), false, true, null, Duration.ZERO);
    }

    /** Réponse 201 retenue jusqu'à l'ouverture du verrou (60 s au plus). */
    public static Reply held(CountDownLatch release) {
      return new Reply(201, result(77, 3), false, false, release, Duration.ZERO);
    }

    public static Reply slow(Duration latency) {
      return new Reply(201, result(77, 3), false, false, null, latency);
    }

    private static String result(long boardId, int cardLinks) {
      return "{\"boardId\":" + boardId + ",\"cardLinks\":" + cardLinks + "}";
    }
  }

  private final ServerSocket server;
  private final AtomicInteger connections = new AtomicInteger();
  private final AtomicInteger active = new AtomicInteger();
  private final AtomicInteger maxActive = new AtomicInteger();
  private final List<Received> requests = new CopyOnWriteArrayList<>();
  private final Queue<Reply> script = new ConcurrentLinkedQueue<>();
  private volatile CountDownLatch received = new CountDownLatch(1);

  public FakeBoard() {
    try {
      server = new ServerSocket(0, 100, InetAddress.getByName("127.0.0.1"));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    Thread.ofPlatform().daemon().name("fake-board").start(this::accept);
  }

  public String url() {
    return "http://127.0.0.1:" + server.getLocalPort();
  }

  public void reset() {
    requests.clear();
    script.clear();
    connections.set(0);
    maxActive.set(0);
    received = new CountDownLatch(1);
  }

  /** Réponses des prochaines requêtes, dans l'ordre ; ensuite 201 (tableau 77, 3 liens). */
  public void script(Reply... replies) {
    script.addAll(List.of(replies));
  }

  public List<Received> requests() {
    return requests;
  }

  public int connections() {
    return connections.get();
  }

  public int maxConcurrent() {
    return maxActive.get();
  }

  /** Attend la première requête depuis le dernier {@link #reset()}. */
  public boolean awaitRequest(Duration timeout) {
    try {
      return received.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private void accept() {
    while (!server.isClosed()) {
      try {
        Socket socket = server.accept();
        connections.incrementAndGet();
        Thread.ofVirtual().start(() -> serve(socket));
      } catch (IOException e) {
        return;
      }
    }
  }

  private void serve(Socket socket) {
    try (socket) {
      InputStream in = socket.getInputStream();
      String start = line(in);
      if (start.isEmpty()) {
        return;
      }
      Map<String, String> headers = new LinkedHashMap<>();
      for (String header = line(in); !header.isEmpty(); header = line(in)) {
        int colon = header.indexOf(':');
        headers.put(
            header.substring(0, colon).strip().toLowerCase(Locale.ROOT),
            header.substring(colon + 1).strip());
      }
      int now = active.incrementAndGet();
      try {
        maxActive.accumulateAndGet(now, Math::max);
        String[] parts = start.split(" ");
        requests.add(new Received(parts[0], parts[1], headers, body(in, headers)));
        received.countDown();
        Reply reply = script.poll();
        respond(socket.getOutputStream(), reply == null ? Reply.created(77, 3) : reply);
      } finally {
        active.decrementAndGet();
      }
    } catch (IOException ignored) {
      // client parti : sans objet pour le test
    }
  }

  private static void respond(OutputStream out, Reply reply) throws IOException {
    try {
      if (reply.hold() != null) {
        reply.hold().await(60, TimeUnit.SECONDS);
      }
      if (!reply.latency().isZero()) {
        new CountDownLatch(1).await(reply.latency().toMillis(), TimeUnit.MILLISECONDS);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return;
    }
    if (reply.cutBefore()) {
      return;
    }
    byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
    String head =
        "HTTP/1.1 "
            + reply.status()
            + " X\r\nContent-Type: application/json\r\nContent-Length: "
            + body.length
            + "\r\nConnection: close\r\n\r\n";
    out.write(head.getBytes(StandardCharsets.US_ASCII));
    out.write(body, 0, reply.cutDuring() ? 5 : body.length);
    out.flush();
  }

  private static String line(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int b = in.read(); b != -1 && b != '\n'; b = in.read()) {
      if (b != '\r') {
        out.write(b);
      }
    }
    return out.toString(StandardCharsets.UTF_8);
  }

  private static byte[] body(InputStream in, Map<String, String> headers) throws IOException {
    if ("chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      for (int size = chunkSize(in); size > 0; size = chunkSize(in)) {
        out.write(in.readNBytes(size));
        line(in);
      }
      line(in);
      return out.toByteArray();
    }
    return in.readNBytes(Integer.parseInt(headers.getOrDefault("content-length", "0")));
  }

  private static int chunkSize(InputStream in) throws IOException {
    String size = line(in);
    return size.isEmpty() ? 0 : Integer.parseInt(size.split(";")[0].strip(), 16);
  }

  @Override
  public void close() {
    try {
      server.close();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
