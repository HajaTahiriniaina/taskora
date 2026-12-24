package com.taskora.imports.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Service complet sur Tomcat réel, MariaDB (compte {@code import}), board-service simulé ({@link
 * FakeBoard}), Trello simulé et jetons de {@link Jwt}. Le contexte est fermé après chaque classe
 * (pool de connexions sur la MariaDB partagée).
 */
@Import(TrelloSimulator.Beans.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class ImportWebTestBase extends ImportContextTestBase {
  public static final String IMPORT = "/api/import/trello";
  public static final String CHECK = "/api/import/trello/check";
  public static final String ALICE = "alice@web-it.exemple.test";
  public static final long ALICE_ID = 7001;
  public static final String BOUNDARY = "frontiere-de-test-0123456789";
  protected static final FakeBoard BOARD = new FakeBoard();
  protected static final Path UPLOADS = uploads();
  protected static final JsonMapper JSON = JsonMapper.builder().build();
  private static final HttpClient CLIENT =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(Duration.ofSeconds(5))
          .build();

  @LocalServerPort protected int port;

  @DynamicPropertySource
  static void webProperties(DynamicPropertyRegistry r) {
    registerProperties(
        r,
        Map.of(
            "BOARD_INTERNAL_URL",
            BOARD::url,
            "spring.servlet.multipart.location",
            UPLOADS::toString));
  }

  private static Path uploads() {
    try {
      Path dir = Files.createTempDirectory("import-multipart-");
      dir.toFile().deleteOnExit();
      return dir;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Alice (7001) partage un tableau avec Bob (7002) et « Élodie Durand » (7003) ; « Zoë Nobody »
   * (7004) n'en partage aucun.
   */
  @BeforeEach
  void world() {
    ImportDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.board WHERE id = 7001",
            "DELETE FROM taskora.`user` WHERE id BETWEEN 7001 AND 7099",
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at) VALUES "
                + user(ALICE_ID, ALICE, "Alice Martin")
                + ", "
                + user(7002, "bob@web-it.exemple.test", "Bob Lemoine")
                + ", "
                + user(7003, "elodie@web-it.exemple.test", "Élodie Durand")
                + ", "
                + user(7004, "zoe@web-it.exemple.test", "Zoë Nobody"),
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id) VALUES"
                + " (7001, 'Équipe', 'ocean', '2026-12-01 10:00:00', 7001)",
            "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id) VALUES"
                + " ('owner', 0, '2026-12-01 10:00:00', 7001, 7001),"
                + " ('member', 0, '2026-12-01 10:00:00', 7001, 7002),"
                + " ('member', 0, '2026-12-01 10:00:00', 7001, 7003)"));
    BOARD.reset();
    TrelloSimulator.reset();
  }

  private static String user(long id, String email, String name) {
    return "("
        + id
        + ", '"
        + email
        + "', '"
        + name
        + "', 'h', '#6366f1', '[]', '2026-12-01 10:00:00')";
  }

  protected static String token() {
    return Jwt.symfony(ALICE);
  }

  protected HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .timeout(Duration.ofSeconds(90));
  }

  protected static HttpResponse<String> send(HttpRequest request) {
    return sendAsync(request).join();
  }

  protected static CompletableFuture<HttpResponse<String>> sendAsync(HttpRequest request) {
    return CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  protected static byte[] multipart(String field, String fileName, byte[] content) {
    ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 512);
    out.writeBytes(
        ("--"
                + BOUNDARY
                + "\r\nContent-Disposition: form-data; name=\""
                + field
                + "\"; filename=\""
                + fileName
                + "\"\r\nContent-Type: application/json\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    out.writeBytes(content);
    out.writeBytes(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
    return out.toByteArray();
  }

  protected HttpRequest upload(@Nullable String token, byte[] multipartBody) {
    HttpRequest.Builder builder =
        request(IMPORT)
            .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
            .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody));
    if (token != null) {
      builder.header("Authorization", "Bearer " + token);
    }
    return builder.build();
  }

  protected HttpResponse<String> importFile(byte[] export) {
    return send(upload(token(), multipart("file", "export.json", export)));
  }

  protected HttpResponse<String> check(@Nullable String token, String body) {
    HttpRequest.Builder builder =
        request(CHECK)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    if (token != null) {
      builder.header("Authorization", "Bearer " + token);
    }
    return send(builder.build());
  }

  protected static JsonNode json(HttpResponse<String> r) {
    return JSON.readTree(r.body());
  }

  /** Socket brute : en-têtes d'un envoi annonçant {@code length} octets, puis {@code sent}. */
  protected Socket rawUpload(@Nullable String authorization, long length, byte[] sent) {
    try {
      Socket socket = new Socket();
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      socket.setSoTimeout(45_000);
      String head =
          "POST "
              + IMPORT
              + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: multipart/form-data; boundary="
              + BOUNDARY
              + "\r\nContent-Length: "
              + length
              + (authorization == null ? "" : "\r\nAuthorization: " + authorization)
              + "\r\nConnection: close\r\n\r\n";
      OutputStream out = socket.getOutputStream();
      out.write(head.getBytes(StandardCharsets.US_ASCII));
      out.write(sent);
      out.flush();
      return socket;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Réponse lue sur la socket brute (statut, en-têtes, corps JSON), sans attendre la fermeture : le
   * serveur peut encore attendre le corps annoncé et jamais envoyé.
   */
  protected static String rawResponse(Socket socket) {
    try (socket;
        InputStream in = socket.getInputStream()) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
        out.write(buffer, 0, n);
        String text = out.toString(StandardCharsets.UTF_8);
        int body = text.indexOf("\r\n\r\n");
        if (body >= 0 && text.indexOf('}', body) >= 0) {
          return text;
        }
      }
      return out.toString(StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("aucune réponse sur la socket", e);
    }
  }
}
