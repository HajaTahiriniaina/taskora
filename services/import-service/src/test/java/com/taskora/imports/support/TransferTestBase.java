package com.taskora.imports.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.taskora.imports.application.port.out.MonotonicClockPort;
import com.taskora.imports.application.service.TransferLimits;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tranche T2 de bout en bout : service réel, MariaDB sous le compte {@code import}, Trello simulé,
 * attachment-service simulé ({@link FakeAttachment}) et horloge que le test avance.
 *
 * <p>Monde : Alice (7001) propriétaire, Bob (7002) membre et Élodie (7003) administratrice du
 * tableau 7001 ; Zoë (7004) propriétaire du tableau 7002 seulement ; tableau 7005 à la corbeille.
 */
@Import({TrelloSimulator.Beans.class, TransferTestBase.Clocks.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class TransferTestBase extends ImportContextTestBase {
  public static final int BOARD_ID = 7001;
  public static final int OTHER_BOARD_ID = 7002;
  public static final int TRASHED_BOARD_ID = 7005;
  public static final int CARD = 70010;
  public static final int CARD_2 = 70011;
  public static final String ALICE = "alice@t2-it.exemple.test";
  public static final String BOB = "bob@t2-it.exemple.test";
  public static final String ELODIE = "elodie@t2-it.exemple.test";
  public static final String ZOE = "zoe@t2-it.exemple.test";
  public static final String KEY = TrelloTestCredentials.KEY;
  public static final String TOKEN = TrelloTestCredentials.TOKEN;
  public static final String CREDENTIALS = "{\"key\":\"" + KEY + "\",\"token\":\"" + TOKEN + "\"}";

  protected static final FakeAttachment ATTACHMENT = new FakeAttachment();
  protected static final FakeBoard BOARD = new FakeBoard();
  protected static final Clock CLOCK = new Clock();
  protected static final JsonMapper JSON = JsonMapper.builder().build();
  private static final HttpClient HTTP =
      HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

  @LocalServerPort protected int port;

  /** Horloge monotone réelle, que le test avance ; figée à la demande. */
  public static final class Clock implements MonotonicClockPort {
    private final AtomicLong offset = new AtomicLong();
    private volatile boolean frozen;
    private volatile long frozenAt;

    @Override
    public long nanoTime() {
      return (frozen ? frozenAt : System.nanoTime()) + offset.get();
    }

    /** Arrête le temps réel : seul {@link #advance} fait progresser l'horloge. */
    public void freeze() {
      frozenAt = System.nanoTime();
      frozen = true;
    }

    /** Reprend le temps réel. */
    public void resume() {
      frozen = false;
    }

    public void advance(Duration d) {
      offset.addAndGet(d.toNanos());
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  public static class Clocks {
    @Bean
    @Primary
    MonotonicClockPort testMonotonicClock() {
      return CLOCK;
    }
  }

  /** Échéances courtes : téléchargement 3 s, fenêtre de départ 1 s, envoi 2 s. */
  @TestConfiguration(proxyBeanMethods = false)
  public static class ShortDeadlines {
    @Bean
    @Primary
    TransferLimits testTransferLimits() {
      return new TransferLimits(
          Duration.ofSeconds(40),
          Duration.ofSeconds(3),
          Duration.ofSeconds(1),
          Duration.ofSeconds(2),
          500);
    }
  }

  @DynamicPropertySource
  static void transferProperties(DynamicPropertyRegistry r) {
    registerProperties(
        r, Map.of("ATTACHMENT_INTERNAL_URL", ATTACHMENT::url, "BOARD_INTERNAL_URL", BOARD::url));
  }

  @BeforeEach
  void transferWorld() {
    cleanWorld();
    List<String> sql = new ArrayList<>();
    sql.add(
        "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
            + " VALUES "
            + user(7001, ALICE)
            + ", "
            + user(7002, BOB)
            + ", "
            + user(7003, ELODIE)
            + ", "
            + user(7004, ZOE));
    sql.add(
        "INSERT INTO taskora.board (id, title, background, created_at, owner_id, deleted_at) VALUES"
            + " (7001, 'T2', 'ocean', '2026-12-01 10:00:00', 7001, NULL),"
            + " (7002, 'Autre', 'ocean', '2026-12-01 10:00:00', 7004, NULL),"
            + " (7005, 'Jeté', 'ocean', '2026-12-01 10:00:00', 7001, '2026-12-02 10:00:00')");
    sql.add(
        "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id) VALUES"
            + " ('owner', 0, '2026-12-01 10:00:00', 7001, 7001),"
            + " ('member', 0, '2026-12-01 10:00:00', 7001, 7002),"
            + " ('admin', 0, '2026-12-01 10:00:00', 7001, 7003),"
            + " ('owner', 0, '2026-12-01 10:00:00', 7002, 7004),"
            + " ('owner', 0, '2026-12-01 10:00:00', 7005, 7001)");
    sql.add(
        "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES (7001, 'L', 1,"
            + " 7001), (7002, 'L', 1, 7002), (7005, 'L', 1, 7005)");
    sql.add(
        "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
            + " number, board_id) VALUES"
            + card(CARD, 7001)
            + ","
            + card(CARD_2, 7001)
            + ","
            + card(70020, 7002)
            + ","
            + card(70050, 7005));
    ImportDatabase.rootExecute(sql);
    ATTACHMENT.reset();
    BOARD.reset();
    TrelloSimulator.reset();
  }

  @AfterEach
  void contractRespected() {
    assertThat(ATTACHMENT.violations()).as("écarts au contrat d'attachment").isEmpty();
  }

  private static void cleanWorld() {
    ImportDatabase.rootExecute(
        List.of(
            "DELETE FROM `import`.file_claim",
            "DELETE FROM taskora.trello_import_file WHERE board_id BETWEEN 7001 AND 7099",
            "DELETE FROM taskora.attachment WHERE card_id BETWEEN 70000 AND 79999",
            "DELETE FROM taskora.card WHERE board_id BETWEEN 7001 AND 7099",
            "DELETE FROM taskora.board_list WHERE board_id BETWEEN 7001 AND 7099",
            "DELETE FROM taskora.board_member WHERE board_id BETWEEN 7001 AND 7099",
            "DELETE FROM taskora.board WHERE id BETWEEN 7001 AND 7099",
            "DELETE FROM taskora.`user` WHERE id BETWEEN 7001 AND 7099"));
  }

  private static String user(int id, String email) {
    return "("
        + id
        + ", '"
        + email
        + "', 'n"
        + id
        + "', 'h', '#6366f1', '[]', '2026-12-01 10:00:00')";
  }

  private static String card(int id, int board) {
    return " ("
        + id
        + ", 'c', 1, 0, 'none', '2026-12-01 10:00:00', "
        + board
        + ", "
        + id
        + ", "
        + board
        + ")";
  }

  // ------------------------------------------------------------------ file d'attente

  protected static String trelloId(int n) {
    return String.format("%024x", n);
  }

  protected static String fileUrl(int n) {
    return "https://trello.com/1/cards/"
        + "c".repeat(24)
        + "/attachments/"
        + trelloId(n)
        + "/download/f"
        + n
        + ".bin";
  }

  /** Ligne {@code pending} au format de Symfony ; rend son identifiant. */
  protected static long file(int board, int card, int n, String name) {
    return file(board, card, n, name, fileUrl(n));
  }

  protected static long file(int n) {
    return file(BOARD_ID, CARD, n, "f" + n + ".bin");
  }

  protected static long file(int board, int card, int n, String name, String url) {
    try (Connection c = ImportDatabase.rootConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "INSERT INTO taskora.trello_import_file (trello_id, url, name, bytes, date, cover,"
                    + " status, board_id, card_id, uploader_id) VALUES (?, ?, ?, 10, '2026-05-04"
                    + " 12:34:56', 0, 'pending', ?, ?, 7002)",
                Statement.RETURN_GENERATED_KEYS)) {
      ps.setString(1, trelloId(n));
      ps.setString(2, url);
      ps.setString(3, name);
      ps.setInt(4, board);
      ps.setInt(5, card);
      ps.executeUpdate();
      try (ResultSet rs = ps.getGeneratedKeys()) {
        rs.next();
        return rs.getLong(1);
      }
    } catch (SQLException e) {
      throw new IllegalStateException("SQL de test en échec : " + e.getMessage(), e);
    }
  }

  /** {@code count} lignes du tableau 7001, numérotées à partir de {@code from}. */
  protected static void files(int from, int count, String status, int bytes) {
    StringBuilder sql =
        new StringBuilder(
            "INSERT INTO taskora.trello_import_file (trello_id, url, name, bytes, date, cover,"
                + " status, error, board_id, card_id) VALUES ");
    for (int n = from; n < from + count; n++) {
      sql.append(n == from ? "" : ",")
          .append("('")
          .append(trelloId(n))
          .append("','")
          .append(fileUrl(n))
          .append("','f")
          .append(n)
          .append(".bin',")
          .append(bytes)
          .append(",'2026-05-04 12:34:56',0,'")
          .append(status)
          .append("',")
          .append("failed".equals(status) ? "'x'" : "NULL")
          .append(",7001,70010)");
    }
    ImportDatabase.rootExecute(List.of(sql.toString()));
  }

  protected static void set(long fileId, String assignments) {
    ImportDatabase.rootExecute(
        List.of("UPDATE taskora.trello_import_file SET " + assignments + " WHERE id = " + fileId));
  }

  protected static Map<String, Object> row(long fileId) {
    return ImportDatabase.query(
            "SELECT status, error, attachment_id FROM taskora.trello_import_file WHERE id = ?",
            fileId)
        .getFirst();
  }

  protected static void assertRow(long fileId, String status, @Nullable String error) {
    assertThat(row(fileId).get("status")).isEqualTo(status);
    assertThat(row(fileId).get("error")).isEqualTo(error);
  }

  protected static long count(String status) {
    return ImportDatabase.count(
        "SELECT COUNT(*) FROM taskora.trello_import_file WHERE board_id = 7001 AND status = ?",
        status);
  }

  protected static long claims() {
    return ImportDatabase.count("SELECT COUNT(*) FROM `import`.file_claim");
  }

  protected static void claim(long fileId, int seconds, String owner) {
    ImportDatabase.rootExecute(
        List.of(
            "INSERT INTO `import`.file_claim (file_id, claimed_until, owner) VALUES ("
                + fileId
                + ", UTC_TIMESTAMP(3) + INTERVAL "
                + seconds
                + " SECOND, '"
                + owner
                + "')"));
  }

  protected static long attachments() {
    return ImportDatabase.count(
        "SELECT COUNT(*) FROM taskora.attachment WHERE card_id BETWEEN 70000 AND 79999");
  }

  // ------------------------------------------------------------------ Trello

  /** Tous les téléchargements répondent {@code response}. */
  protected static void trello(ResponseDefinitionBuilder response) {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathMatching("/1/cards/.*")).atPriority(10).willReturn(response));
  }

  /** Réponse propre au fichier {@code n}. */
  protected static void trello(int n, ResponseDefinitionBuilder response) {
    TrelloSimulator.SERVER.stubFor(
        get(urlPathMatching(".*/attachments/" + trelloId(n) + "/.*"))
            .atPriority(1)
            .willReturn(response));
  }

  protected static ResponseDefinitionBuilder ok(String body) {
    return aResponse().withStatus(200).withBody(body);
  }

  protected static ResponseDefinitionBuilder status(int status) {
    return aResponse().withStatus(status).withBody("réponse de Trello jamais lue");
  }

  /** Téléchargement qui n'aboutit pas avant l'échéance : un octet régulier, sans silence long. */
  protected static ResponseDefinitionBuilder dribble(Duration total) {
    int chunks = (int) Math.max(2, total.toMillis() / 500);
    return ok("x".repeat(chunks)).withChunkedDribbleDelay(chunks, (int) total.toMillis());
  }

  protected static int downloads() {
    return TrelloSimulator.SERVER.getAllServeEvents().size();
  }

  // ------------------------------------------------------------------ disque et socket

  /**
   * Fichiers d'au moins {@code minSize} octets de {@code java.io.tmpdir} dont le début contient
   * {@code marker}, hors corps reçus par les services simulés : quel que soit le nom choisi par le
   * service, un fichier téléchargé est retrouvé par son contenu.
   */
  protected static List<Path> temporaryFiles(String marker, long minSize) {
    List<Path> found = new ArrayList<>();
    try (Stream<Path> list = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
      list.filter(p -> !p.getFileName().toString().startsWith("fake-attachment-"))
          .forEach(p -> {
            try (InputStream in = Files.isRegularFile(p) ? Files.newInputStream(p) : null) {
              if (in != null
                  && Files.size(p) >= minSize
                  && new String(in.readNBytes(4096), StandardCharsets.ISO_8859_1)
                      .contains(marker)) {
                found.add(p);
              }
            } catch (IOException ignored) {
              // fichier d'un autre processus, ou disparu
            }
          });
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return found;
  }

  /**
   * Socket brute : annonce {@code length} octets de corps, n'envoie que {@code sent}, et rend la
   * réponse reçue en 15 s ({@code ""} sinon).
   */
  protected String raw(String path, @Nullable String email, long length, byte[] sent) {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      socket.setSoTimeout(15_000);
      String head =
          "POST "
              + path
              + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Type: application/json"
              + "\r\nContent-Length: "
              + length
              + (email == null ? "" : "\r\nAuthorization: Bearer " + Jwt.symfony(email))
              + "\r\n\r\n";
      OutputStream out = socket.getOutputStream();
      out.write(head.getBytes(StandardCharsets.US_ASCII));
      out.write(sent);
      out.flush();
      ByteArrayOutputStream response = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      try {
        InputStream in = socket.getInputStream();
        for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
          response.write(buffer, 0, n);
          String text = response.toString(StandardCharsets.UTF_8);
          int body = text.indexOf("\r\n\r\n");
          if (body >= 0 && text.indexOf('}', body) >= 0) {
            break;
          }
        }
      } catch (SocketTimeoutException ignored) {
        // le service attend la suite du corps
      }
      return response.toString(StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // ------------------------------------------------------------------ HTTP

  protected static String base(int board) {
    return "/api/boards/" + board + "/trello-files";
  }

  protected HttpRequest request(
      String method, String path, @Nullable String email, @Nullable String body) {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .timeout(Duration.ofSeconds(150))
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    if (email != null) {
      b.header("Authorization", "Bearer " + Jwt.symfony(email));
    }
    return b.build();
  }

  protected static HttpResponse<String> send(HttpRequest request) {
    try {
      return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  protected HttpResponse<String> transfer(int board) {
    return send(request("POST", base(board) + "/transfer", ALICE, CREDENTIALS));
  }

  /** Une passe du tableau 7001, attendue en 200. */
  protected JsonNode pass() {
    HttpResponse<String> r = transfer(BOARD_ID);
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return JSON.readTree(r.body());
  }

  protected JsonNode state() {
    HttpResponse<String> r = send(request("GET", base(BOARD_ID), ALICE, null));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return JSON.readTree(r.body());
  }

  protected JsonNode retry() {
    HttpResponse<String> r = send(request("POST", base(BOARD_ID) + "/retry", ALICE, null));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    return JSON.readTree(r.body());
  }

  protected static JsonNode tree(String json) {
    return JSON.readTree(json);
  }

  protected static @Nullable Integer retryAfter(JsonNode pass) {
    assertThat(pass.has("retryAfter")).isTrue();
    return pass.get("retryAfter").isNull() ? null : pass.get("retryAfter").asInt();
  }
}
