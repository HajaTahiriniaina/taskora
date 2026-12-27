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
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * board-service simulé sur une socket brute : compte les connexions, garde les requêtes telles que
 * reçues et permet de perdre la réponse (coupure avant ou pendant), de répondre n'importe quel
 * statut ou de retenir la réponse. Les requêtes d'abandon sont contrôlées contre
 * board-service.internal.yaml ({@link #violations()}) et reçoivent 204 par défaut.
 */
public final class FakeBoard implements AutoCloseable {
  private static final JsonMapper JSON = JsonMapper.builder().build();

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
      Duration latency,
      long padded) {
    public static Reply of(int status, String body) {
      return new Reply(status, body, false, false, null, Duration.ZERO, 0);
    }

    public static Reply created(long boardId, int cardLinks) {
      return of(201, result(boardId, cardLinks));
    }

    public static Reply error(int status) {
      return of(status, "{\"error\":\"erreur simulée de board\"}");
    }

    /** La requête est lue en entier, puis la connexion est fermée sans réponse. */
    public static Reply cut() {
      return new Reply(0, "", true, false, null, Duration.ZERO, 0);
    }

    /** En-têtes puis corps tronqué. */
    public static Reply truncated() {
      return new Reply(201, result(77, 3), false, true, null, Duration.ZERO, 0);
    }

    /** Réponse 201 retenue jusqu'à l'ouverture du verrou (60 s au plus). */
    public static Reply held(CountDownLatch release) {
      return new Reply(201, result(77, 3), false, false, release, Duration.ZERO, 0);
    }

    public static Reply slow(Duration latency) {
      return new Reply(201, result(77, 3), false, false, null, latency, 0);
    }

    /** 204 de l'abandon. */
    public static Reply noContent() {
      return of(204, "");
    }

    /** 204 retenu jusqu'à l'ouverture du verrou (60 s au plus). */
    public static Reply heldNoContent(CountDownLatch release) {
      return new Reply(204, "", false, false, release, Duration.ZERO, 0);
    }

    /** Corps de {@code length} octets, envoyé tant que le client lit. */
    public static Reply flood(int status, long length) {
      return new Reply(status, "", false, false, null, Duration.ZERO, length);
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
  private final List<String> violations = new CopyOnWriteArrayList<>();
  private final AtomicLong written = new AtomicLong();
  private volatile CountDownLatch flooded = new CountDownLatch(1);
  private volatile Consumer<Received> hook = r -> {};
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
    violations.clear();
    written.set(0);
    flooded = new CountDownLatch(1);
    hook = r -> {};
    received = new CountDownLatch(1);
  }

  /** Réponses des prochaines requêtes, dans l'ordre ; ensuite 201 (tableau 77, 3 liens). */
  public void script(Reply... replies) {
    script.addAll(List.of(replies));
  }

  public List<Received> requests() {
    return requests;
  }

  /** Écarts au contrat des requêtes d'abandon reçues. */
  public List<String> violations() {
    return violations;
  }

  /** Action exécutée à la réception d'une requête, avant la réponse. */
  public void onRequest(Consumer<Received> action) {
    hook = action;
  }

  /** Octets d'une réponse {@link Reply#flood} que le client a laissé envoyer. */
  public long written() {
    try {
      flooded.await(30, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return written.get();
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
        Received request = new Received(parts[0], parts[1], headers, body(in, headers));
        requests.add(request);
        boolean abandon = request.path().endsWith("/abandon");
        if (abandon) {
          check(request);
        }
        received.countDown();
        hook.accept(request);
        Reply reply = script.poll();
        if (reply == null) {
          reply = abandon ? Reply.noContent() : Reply.created(77, 3);
        }
        respond(socket.getOutputStream(), reply);
      } finally {
        active.decrementAndGet();
      }
    } catch (IOException ignored) {
      // client parti : sans objet pour le test
    }
  }

  private static final Pattern ABANDON_PATH =
      Pattern.compile("^/internal/imports/trello/([1-9][0-9]{0,9})/abandon$");

  /** board-service.internal.yaml, {@code abandonTrelloFiles}. */
  private void check(Received r) {
    var path = ABANDON_PATH.matcher(r.path());
    require(path.matches() && Long.parseLong(path.group(1)) <= Integer.MAX_VALUE, "chemin");
    require("POST".equals(r.method()), "méthode");
    require(Sentinels.SECRET_TO_BOARD.equals(r.header("X-Internal-Secret")), "secret");
    require(r.header("Authorization") == null, "Authorization");
    require(String.valueOf(r.header("Content-Type")).startsWith("application/json"), "type");
    require(r.body().length <= 4 * 1024 * 1024, "plus de 4 Mio");
    try {
      JsonNode root = JSON.readTree(r.body());
      require(root.isObject() && root.propertyNames().equals(Set.of("files")), "racine");
      JsonNode files = root.path("files");
      require(files.isArray() && files.size() >= 1 && files.size() <= 500, "files : 1 à 500");
      for (JsonNode f : files) {
        require(f.propertyNames().equals(Set.of("cardId", "name", "url")), "champs");
        JsonNode card = f.path("cardId");
        require(card.isIntegralNumber() && card.canConvertToInt() && card.asInt() >= 1, "cardId");
        require(text(f.path("name"), 255), "name");
        require(text(f.path("url"), 1000), "url");
      }
    } catch (JacksonException e) {
      violations.add("JSON illisible");
    }
  }

  private static boolean text(JsonNode node, int max) {
    if (!node.isString()) {
      return false;
    }
    String value = node.stringValue();
    int length = value.codePointCount(0, value.length());
    return length >= 1 && length <= max;
  }

  private void require(boolean ok, String what) {
    if (!ok) {
      violations.add(what);
    }
  }

  private void respond(OutputStream out, Reply reply) throws IOException {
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
            + (reply.padded() > 0 ? reply.padded() : body.length)
            + "\r\nConnection: close\r\n\r\n";
    out.write(head.getBytes(StandardCharsets.US_ASCII));
    if (reply.padded() > 0) {
      flood(out, reply.padded());
      return;
    }
    out.write(body, 0, reply.cutDuring() ? 5 : body.length);
    out.flush();
  }

  private void flood(OutputStream out, long length) {
    byte[] block = " ".repeat(64 * 1024).getBytes(StandardCharsets.US_ASCII);
    try {
      for (long left = length; left > 0; left -= block.length) {
        int n = (int) Math.min(block.length, left);
        out.write(block, 0, n);
        written.addAndGet(n);
      }
      out.flush();
    } catch (IOException ignored) {
      // le client a cessé de lire
    } finally {
      flooded.countDown();
    }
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
