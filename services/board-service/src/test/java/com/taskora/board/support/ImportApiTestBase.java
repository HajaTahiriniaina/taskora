package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.TestPropertySource;

/**
 * Base des tests de {@code POST /internal/imports/trello} : board-service réel, secret d'import
 * posé sous son <b>nom de variable</b> ({@code INTERNAL_SECRET_IMPORT_TO_BOARD}, relié par {@code
 * application.yml}), jeu {@code board-import.sql} et droit {@code INSERT} sur {@code
 * trello_import_file} accordé comme le fera {@code BOARD_GRANT_TRELLO_IMPORT=on} (I-ADR-10).
 */
@TestPropertySource(
    properties = {
      "INTERNAL_SECRET_IMPORT_TO_BOARD=" + ImportApiTestBase.SECRET,
      // Contexte en cache à côté des autres, sur la même MariaDB : pas de connexions gardées.
      "spring.datasource.hikari.minimum-idle=1",
      "spring.datasource.hikari.idle-timeout=10000"
    })
public abstract class ImportApiTestBase extends ApiTestBase {
  public static final String SECRET = "test-import-to-board-0123456789abcdef0123";
  protected static final String PATH = "/internal/imports/trello";
  private static final String GRANT =
      "GRANT INSERT ON `taskora`.`trello_import_file` TO 'board'@'%'";
  private static final String REVOKE =
      "REVOKE INSERT ON `taskora`.`trello_import_file` FROM 'board'@'%'";
  private static final HttpClient CLIENT =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  @BeforeEach
  void importWorld() {
    BoardDatabase.reset();
    try (Connection c = BoardDatabase.rootConnection()) {
      ScriptUtils.executeSqlScript(c, new ClassPathResource("fixtures/board-import.sql"));
    } catch (SQLException e) {
      throw new IllegalStateException("chargement du jeu d'import impossible", e);
    }
    BoardDatabase.rootExecute(List.of(GRANT));
  }

  @AfterEach
  void revokeImportGrant() {
    BoardDatabase.rootExecute(List.of(REVOKE));
  }

  protected static String key() {
    return UUID.randomUUID().toString();
  }

  /** Appel avec le bon secret, réponse validée contre board-service.internal.yaml. */
  protected Response apply(@Nullable String key, byte[] body) {
    RequestSpecification spec =
        internal().contentType("application/json").header("X-Internal-Secret", SECRET).body(body);
    if (key != null) {
      spec = spec.header("Idempotency-Key", key);
    }
    return spec.post(PATH);
  }

  protected Response apply(Map<String, Object> command) {
    return apply(key(), ImportCommands.bytes(command));
  }

  /** Client HTTP brut et asynchrone (concurrence, grands corps). */
  protected CompletableFuture<HttpResponse<String>> applyAsync(String key, byte[] body) {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
            .timeout(Duration.ofSeconds(150))
            .header("Content-Type", "application/json")
            .header("X-Internal-Secret", SECRET)
            .header("Idempotency-Key", key)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build();
    return CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  /** 201 attendu ; rend l'identifiant du tableau. */
  protected static int created(Response r) {
    assertStatus(r, 201);
    return json(r).get("boardId").asInt();
  }

  protected static boolean tableExists(String schema, String table) {
    return count(
            "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?",
            schema,
            table)
        == 1;
  }

  /** Lignes de {@code board.import_receipt}, -1 si la table manque (V3, lot CB). */
  protected static long receipts() {
    return tableExists("board", "import_receipt")
        ? count("SELECT COUNT(*) FROM board.import_receipt")
        : -1;
  }

  /** Contenu de toutes les tables de taskora, outbox et reçus. */
  protected static Map<String, Object> everything() {
    Map<String, Object> out = new LinkedHashMap<>(BoardDatabase.dataFingerprint());
    out.put("board.import_receipt", receipts());
    return out;
  }

  /** Rien d'écrit nulle part (la table des reçus doit exister et rester inchangée). */
  protected static void assertNothingWritten(Map<String, Object> before) {
    assertThat(everything()).as("aucune ligne écrite").isEqualTo(before);
    assertThat(receipts()).as("board.import_receipt existe (V3) et reste vide").isZero();
  }

  protected static long boardsNamed(String title) {
    return count("SELECT COUNT(*) FROM taskora.board WHERE title = ?", title);
  }
}
