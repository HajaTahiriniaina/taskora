package com.taskora.imports.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * attachment-service simulé sur une socket brute, modèle de {@link FakeBoard}. Chaque requête est
 * contrôlée contre {@code attachment-service.imports.internal.yaml} (secret, clé d'idempotence,
 * {@code X-Import-Target}, parties, formats, {@code file} en dernier) ; tout écart est noté dans
 * {@link #violations()} et répondu 400. Par défaut, elle crée la pièce jointe (compte root) et
 * garde un reçu par clé, comme le vrai service.
 */
public final class FakeAttachment implements AutoCloseable {

  /** Copie reçue ; le fichier n'est pas gardé en mémoire. */
  public record Call(
      String method,
      String path,
      Map<String, String> headers,
      List<String> parts,
      Map<String, String> fields,
      long fileSize,
      String head) {
    public @Nullable String header(String name) {
      return headers.get(name.toLowerCase(Locale.ROOT));
    }

    public @Nullable String field(String name) {
      return fields.get(name);
    }
  }

  /** Comportement d'une réponse ; {@code status} 0 : comportement normal. */
  public record Reply(int status, String body, Kind kind, Duration delay, long declared) {
    /** Variantes. */
    public enum Kind {
      NORMAL,
      FIXED,
      LOST,
      CUT,
      TRUNCATED
    }

    public static Reply of(int status) {
      return of(status, "{\"error\":\"erreur simulée d'attachment\"}");
    }

    public static Reply of(int status, String body) {
      return new Reply(status, body, Kind.FIXED, Duration.ZERO, body.length());
    }

    /** La copie est faite, la réponse est perdue. */
    public static Reply lost() {
      return new Reply(0, "", Kind.LOST, Duration.ZERO, 0);
    }

    /** Connexion fermée sans rien faire ni répondre. */
    public static Reply cut() {
      return new Reply(0, "", Kind.CUT, Duration.ZERO, 0);
    }

    public static Reply truncated() {
      return new Reply(201, "{\"attachmentId\":1,", Kind.TRUNCATED, Duration.ZERO, 200);
    }

    public static Reply slow(Duration delay) {
      return new Reply(0, "", Kind.NORMAL, delay, 0);
    }

    /** 201 valide suivi d'espaces jusqu'à {@code length} octets, envoyés tant que le client lit. */
    public static Reply padded(long length) {
      return new Reply(201, "", Kind.FIXED, Duration.ZERO, length);
    }
  }

  private static final String BOUNDARY_PARAMETER = "boundary=";
  private static final Pattern NAME =
      Pattern.compile("(?i)content-disposition:.*?;\\s*name=\"([^\"]*)\"");
  private static final Pattern KEY = Pattern.compile("^trello-file-[1-9][0-9]{0,9}$");
  private static final Map<String, Pattern> FIELDS =
      Map.of(
          "boardId", Pattern.compile("^[1-9][0-9]{0,9}$"),
          "cardId", Pattern.compile("^[1-9][0-9]{0,9}$"),
          "uploaderId", Pattern.compile("^[1-9][0-9]{0,9}$"),
          "trelloId", Pattern.compile("^[a-f0-9]{24}$"),
          "date", Pattern.compile("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$"),
          "cover", Pattern.compile("^(true|false)$"));

  private final int port;
  private volatile ServerSocket server;
  private final List<Call> calls = new CopyOnWriteArrayList<>();
  private final List<String> violations = new CopyOnWriteArrayList<>();
  private final Queue<Reply> script = new ConcurrentLinkedQueue<>();
  private final Map<String, String> receipts = new ConcurrentHashMap<>();
  private final AtomicInteger connections = new AtomicInteger();
  private final AtomicInteger active = new AtomicInteger();
  private final AtomicInteger maxActive = new AtomicInteger();
  private final AtomicInteger created = new AtomicInteger();
  private final AtomicLong written = new AtomicLong();
  private volatile Consumer<Call> hook = c -> {};
  private volatile CountDownLatch done = new CountDownLatch(0);

  public FakeAttachment() {
    server = listen(0);
    port = server.getLocalPort();
  }

  private ServerSocket listen(int wanted) {
    try {
      ServerSocket s = new ServerSocket();
      s.setReuseAddress(true);
      s.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), wanted), 100);
      Thread.ofPlatform().daemon().name("fake-attachment").start(() -> accept(s));
      return s;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public String url() {
    return "http://127.0.0.1:" + port;
  }

  /** Ferme l'écoute : les connexions sont refusées jusqu'au prochain {@link #reset()}. */
  public void refuseConnections() {
    close();
  }

  public void reset() {
    if (server.isClosed()) {
      server = listen(port);
    }
    calls.clear();
    violations.clear();
    script.clear();
    receipts.clear();
    connections.set(0);
    maxActive.set(0);
    created.set(0);
    written.set(0);
    hook = c -> {};
    done = new CountDownLatch(0);
  }

  public void script(Reply... replies) {
    script.addAll(List.of(replies));
  }

  /** Action exécutée à la réception d'une requête, avant la réponse. */
  public void onCall(Consumer<Call> action) {
    hook = action;
  }

  public List<Call> calls() {
    return calls;
  }

  public List<String> violations() {
    return violations;
  }

  public int connections() {
    return connections.get();
  }

  public int maxConcurrent() {
    return maxActive.get();
  }

  /** Pièces jointes réellement créées. */
  public int created() {
    return created.get();
  }

  /** Octets de la dernière réponse remplie que le client a laissé envoyer. */
  public long written() {
    try {
      done.await(30, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    return written.get();
  }

  private void accept(ServerSocket listening) {
    while (!listening.isClosed()) {
      try {
        Socket socket = listening.accept();
        connections.incrementAndGet();
        Thread.ofVirtual().start(() -> serve(socket));
      } catch (IOException e) {
        return;
      }
    }
  }

  private void serve(Socket socket) {
    Path body = null;
    try (socket) {
      InputStream in = socket.getInputStream();
      String start = line(in);
      if (start.isEmpty()) {
        return;
      }
      Map<String, String> headers = new LinkedHashMap<>();
      for (String h = line(in); !h.isEmpty(); h = line(in)) {
        int colon = h.indexOf(':');
        headers.put(
            h.substring(0, colon).strip().toLowerCase(Locale.ROOT), h.substring(colon + 1).strip());
      }
      maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
      try {
        body = Files.createTempFile("fake-attachment-", ".body");
        try (OutputStream out = Files.newOutputStream(body)) {
          copyBody(in, headers, out);
        }
        String[] request = start.split(" ");
        Call call = parse(request[0], request[1], headers, body);
        calls.add(call);
        try {
          hook.accept(call);
        } catch (RuntimeException e) {
          violations.add("action du test en échec : " + e.getMessage());
        }
        answer(socket.getOutputStream(), call, script.poll());
      } finally {
        active.decrementAndGet();
      }
    } catch (IOException ignored) {
      // client parti : sans objet
    } finally {
      if (body != null) {
        try {
          Files.deleteIfExists(body);
        } catch (IOException ignored) {
          // fichier de test
        }
      }
    }
  }

  private void answer(OutputStream out, Call call, @Nullable Reply scripted) throws IOException {
    Reply reply =
        scripted == null ? new Reply(0, "", Reply.Kind.NORMAL, Duration.ZERO, 0) : scripted;
    if (!reply.delay().isZero()) {
      try {
        new CountDownLatch(1).await(reply.delay().toMillis(), TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
    }
    switch (reply.kind()) {
      case CUT -> {
        return;
      }
      case LOST -> copy(call);
      case TRUNCATED -> {
        head(out, reply.status(), reply.declared());
        out.write(reply.body().getBytes(StandardCharsets.UTF_8));
        out.flush();
      }
      case FIXED -> {
        if (reply.body().isEmpty() && reply.declared() > 0) {
          pad(out, call, reply);
        } else {
          respond(out, reply.status(), reply.body());
        }
      }
      case NORMAL -> {
        if (!violations.isEmpty()) {
          respond(out, 400, "{\"error\":\"Corps invalide.\"}");
          return;
        }
        String key = String.valueOf(call.header("idempotency-key"));
        String known = receipts.get(key);
        respond(out, known == null ? 201 : 200, known == null ? copy(call) : known);
      }
    }
  }

  private void pad(OutputStream out, Call call, Reply reply) throws IOException {
    done = new CountDownLatch(1);
    try {
      byte[] json = copy(call).getBytes(StandardCharsets.UTF_8);
      head(out, reply.status(), reply.declared());
      out.write(json);
      written.set(json.length);
      byte[] spaces = new byte[8192];
      java.util.Arrays.fill(spaces, (byte) ' ');
      for (long left = reply.declared() - json.length; left > 0; ) {
        int n = (int) Math.min(left, spaces.length);
        out.write(spaces, 0, n);
        written.addAndGet(n);
        left -= n;
      }
      out.flush();
    } finally {
      done.countDown();
    }
  }

  /** Crée la pièce jointe comme le ferait le service et garde le reçu. */
  private String copy(Call call) {
    String key = "2026/12/" + Sentinels.hex(16) + "/fichier";
    try (Connection c = ImportDatabase.rootConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at,"
                    + " card_id, uploader_id) VALUES (?, ?, 'application/octet-stream', ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
      ps.setString(1, call.field("name"));
      ps.setString(2, key);
      ps.setLong(3, call.fileSize());
      ps.setString(4, call.field("date"));
      ps.setString(5, call.field("cardId"));
      ps.setString(6, call.field("uploaderId"));
      ps.executeUpdate();
      try (ResultSet rs = ps.getGeneratedKeys()) {
        rs.next();
        String json =
            "{\"attachmentId\":" + rs.getLong(1) + ",\"key\":\"" + key + "\",\"image\":false}";
        receipts.put(String.valueOf(call.header("idempotency-key")), json);
        created.incrementAndGet();
        return json;
      }
    } catch (SQLException e) {
      violations.add("copie simulée impossible : " + e.getMessage());
      return "{}";
    }
  }

  private Call parse(String method, String path, Map<String, String> headers, Path body)
      throws IOException {
    List<String> names = new ArrayList<>();
    Map<String, String> fields = new LinkedHashMap<>();
    long fileSize = -1;
    String fileHead = "";
    check("POST".equals(method), "méthode " + method);
    check("/internal/imports/files".equals(path), "chemin " + path);
    check(
        Sentinels.SECRET_TO_ATTACHMENT.equals(headers.get("x-internal-secret")), "secret interne");
    check(KEY.matcher(headers.getOrDefault("idempotency-key", "")).matches(), "Idempotency-Key");
    String type = headers.getOrDefault("content-type", "");
    int at = type.indexOf(BOUNDARY_PARAMETER);
    check(type.startsWith("multipart/form-data") && at > 0, "Content-Type " + type);
    if (at < 0) {
      return new Call(method, path, headers, names, fields, fileSize, fileHead);
    }
    String boundary =
        type.substring(at + BOUNDARY_PARAMETER.length()).replace("\"", "").split(";")[0];
    String dash = "--" + boundary;
    try (RandomAccessFile file = new RandomAccessFile(body.toFile(), "r")) {
      byte[] start = new byte[(int) Math.min(file.length(), 64 * 1024)];
      file.readFully(start);
      String text = new String(start, StandardCharsets.ISO_8859_1);
      int position = text.indexOf(dash);
      while (position >= 0 && !text.startsWith("--", position + dash.length())) {
        int headersEnd = text.indexOf("\r\n\r\n", position);
        if (headersEnd < 0) {
          break;
        }
        String partHeaders = text.substring(position + dash.length() + 2, headersEnd);
        check(partHeaders.length() <= 8192, "en-têtes de partie de plus de 8 Kio");
        Matcher m = NAME.matcher(partHeaders);
        String name = m.find() ? m.group(1) : "";
        check(!names.contains(name), "partie en double : " + name);
        check(
            "file".equals(name) || "name".equals(name) || FIELDS.containsKey(name),
            "partie inconnue : " + name);
        names.add(name);
        int content = headersEnd + 4;
        if ("file".equals(name)) {
          byte[] trailer = ("\r\n" + dash + "--").getBytes(StandardCharsets.ISO_8859_1);
          byte[] tail = new byte[(int) Math.min(file.length(), trailer.length + 4L)];
          file.seek(file.length() - tail.length);
          file.readFully(tail);
          int closing = new String(tail, StandardCharsets.ISO_8859_1).indexOf("\r\n" + dash + "--");
          check(closing >= 0, "file n'est pas la dernière partie");
          long end = file.length() - tail.length + Math.max(0, closing);
          fileSize = end - content;
          fileHead =
              text.substring(
                  content, (int) Math.min(text.length(), content + Math.min(64, fileSize)));
          break;
        }
        int next = text.indexOf("\r\n" + dash, content);
        check(next >= 0, "partie non terminée : " + name);
        if (next < 0) {
          break;
        }
        check(next - content <= 4096, "champ de plus de 4 Kio : " + name);
        fields.put(name, utf8(start, content, next - content, name));
        position = next + 2;
      }
    }
    check(names.size() <= 8, "plus de 8 parties");
    check(!names.isEmpty() && "file".equals(names.getLast()), "file en dernier : " + names);
    for (String required : List.of("boardId", "cardId", "trelloId", "name", "date", "cover")) {
      check(fields.containsKey(required), "champ absent : " + required);
    }
    FIELDS.forEach((name, pattern) -> {
      String value = fields.get(name);
      check(value == null || pattern.matcher(value).matches(), "format de " + name);
    });
    String name = fields.getOrDefault("name", "");
    int length = name.codePointCount(0, name.length());
    check(length >= 1 && length <= 255, "longueur de name");
    check(
        (fields.get("boardId") + "/" + fields.get("cardId") + "/" + fields.get("trelloId"))
            .equals(headers.get("x-import-target")),
        "X-Import-Target différent des champs : " + headers.get("x-import-target"));
    return new Call(method, path, headers, names, fields, fileSize, fileHead);
  }

  private String utf8(byte[] bytes, int off, int len, String name) {
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .decode(ByteBuffer.wrap(bytes, off, len))
          .toString();
    } catch (CharacterCodingException e) {
      violations.add("UTF-8 invalide : " + name);
      return "";
    }
  }

  private void check(boolean condition, String violation) {
    if (!condition) {
      violations.add(violation);
    }
  }

  private static void head(OutputStream out, int status, long length) throws IOException {
    out.write(
        ("HTTP/1.1 "
                + status
                + " X\r\nContent-Type: application/json\r\nContent-Length: "
                + length
                + "\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
  }

  private static void respond(OutputStream out, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    head(out, status, bytes.length);
    out.write(bytes);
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

  private static void copyBody(InputStream in, Map<String, String> headers, OutputStream out)
      throws IOException {
    if ("chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
      for (int size = chunkSize(in); size > 0; size = chunkSize(in)) {
        transfer(in, out, size);
        line(in);
      }
      line(in);
    } else {
      transfer(in, out, Long.parseLong(headers.getOrDefault("content-length", "0")));
    }
  }

  private static void transfer(InputStream in, OutputStream out, long length) throws IOException {
    byte[] block = new byte[64 * 1024];
    for (long left = length; left > 0; ) {
      int n = in.read(block, 0, (int) Math.min(left, block.length));
      if (n < 0) {
        throw new IOException("corps coupé");
      }
      out.write(block, 0, n);
      left -= n;
    }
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
