package com.taskora.board.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.BoardServiceApplication;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5Fixture;
import com.taskora.board.support.TokenVectors;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-TRASH-024, SC-TRASH-025 — {@code --board.unused-files} lancé comme {@code main} sur une vraie
 * base MariaDB : liste sur l'entrée standard, nombres sur la sortie standard, journaux ailleurs.
 */
class UnusedFilesCommandIT {
  private static final String ORPHAN = "2026/06/0f0000000000000000000000000000a1.png";
  private static final String ORPHAN_2 = "2026/06/0f0000000000000000000000000000a2/devis.pdf";
  private static final String CITED = "2026/06/0f0000000000000000000000000000a3.webp";

  /** Original, miniature, aperçu et originaux d'autres cartes : tous utilisés. */
  private static final List<String> USED =
      List.of(
          T5Fixture.KEY_PHOTO, T5Fixture.KEY_THUMB, T5Fixture.KEY_PREVIEW, T5Fixture.KEY_BOARD_B);

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String IDENTITY_TO_BOARD = secret("test-identity-to-board-");
  private static final String BOARD_TO_NOTIFICATION = secret("test-board-to-notification-");
  private static final String BOARD_TO_ATTACHMENT = secret("test-board-to-attachment-");

  private static String secret(String prefix) {
    byte[] b = new byte[16];
    new SecureRandom().nextBytes(b);
    return prefix + HexFormat.of().formatHex(b);
  }

  @BeforeAll
  static void schemaAtCurrentVersion() {
    Flyway.configure()
        .dataSource(
            BoardDatabase.jdbcUrl("taskora"),
            BoardDatabase.BOARD_USER,
            BoardDatabase.BOARD_PASSWORD)
        .schemas("board")
        .defaultSchema("board")
        .createSchemas(false)
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  @AfterAll
  static void closeRootPool() {
    BoardDatabase.closeRootPool();
  }

  @BeforeEach
  void data() {
    BoardDatabase.loadReference();
    T5Fixture.load();
  }

  private record Launched(OptionalInt code, String stdout, String stderr) {}

  private static String[] arguments(String... options) {
    List<String> args = new ArrayList<>();
    args.add("--server.port=0");
    args.add("--spring.datasource.url=" + BoardDatabase.jdbcUrl("taskora"));
    args.add("--spring.datasource.username=" + BoardDatabase.BOARD_USER);
    args.add("--spring.datasource.password=" + BoardDatabase.BOARD_PASSWORD);
    args.add("--board.jwt.public-key-path=" + TokenVectors.shared().publicPem());
    args.add("--board.internal.identity-to-board-secret=" + IDENTITY_TO_BOARD);
    args.add("--NOTIFICATION_INTERNAL_URL=http://127.0.0.1:9");
    args.add("--INTERNAL_SECRET_BOARD_TO_NOTIFICATION=" + BOARD_TO_NOTIFICATION);
    args.add("--STORAGE_INTERNAL_URL=http://127.0.0.1:9");
    args.add("--INTERNAL_SECRET_BOARD_TO_ATTACHMENT=" + BOARD_TO_ATTACHMENT);
    args.add("--board.legacy.schema=taskora");
    args.add("--board.legacy.zone=Europe/Paris");
    args.add("--board.routing.marker=false");
    args.addAll(List.of(options));
    return args.toArray(String[]::new);
  }

  private static Launched launch(String input, String... options) {
    InputStream in = System.in;
    PrintStream out = System.out;
    PrintStream err = System.err;
    ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
    ByteArrayOutputStream capturedErr = new ByteArrayOutputStream();
    System.setIn(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
    System.setOut(new PrintStream(capturedOut, true, StandardCharsets.UTF_8));
    System.setErr(new PrintStream(capturedErr, true, StandardCharsets.UTF_8));
    try {
      OptionalInt code = BoardServiceApplication.launch(arguments(options));
      return new Launched(
          code,
          capturedOut.toString(StandardCharsets.UTF_8),
          capturedErr.toString(StandardCharsets.UTF_8));
    } finally {
      System.setIn(in);
      System.setOut(out);
      System.setErr(err);
    }
  }

  private static String list(List<String> used, String... others) {
    List<String> lines = new ArrayList<>(used);
    lines.addAll(List.of(others));
    lines.add("fin " + lines.size());
    return String.join("\n", lines) + "\n";
  }

  private static List<Map<String, Object>> messages() {
    return BoardDatabase.query("SELECT * FROM board.outbox_message ORDER BY id");
  }

  private static List<String> releasedKeys() {
    List<String> keys = new ArrayList<>();
    for (Map<String, Object> m : messages()) {
      JsonNode payload = JSON.readTree(String.valueOf(m.get("payload")));
      assertThat(payload.propertyNames()).containsExactlyInAnyOrder("eventId", "keys");
      payload.get("keys").forEach(k -> keys.add(k.asString()));
    }
    return keys;
  }

  private static void assertNoName(Launched r) {
    assertThat(r.stdout() + r.stderr())
        .doesNotContain("0f00000000000")
        .doesNotContain("devis")
        .doesNotContain(T5Fixture.KEY_PHOTO)
        .doesNotContain("Tomcat");
  }

  @Test
  @DisplayName(
      "SC-TRASH-024 — count : nombres seuls sur la sortie standard, journaux sur l'erreur standard, base intacte")
  void count() {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Launched r = launch(list(USED, ORPHAN, ORPHAN_2), "--board.unused-files=count");
    assertThat(r.code()).as(r.stderr()).isEqualTo(OptionalInt.of(0));
    assertThat(r.stdout())
        .isEqualTo(
            """
            fichiers.total=6
            fichiers.utilises=4
            fichiers.inutilises=2
            fichiers.confirmation-requise=0
            """);
    assertThat(r.stderr()).as("journaux").contains("INFO");
    assertNoName(r);
    assertThat(messages()).isEmpty();
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-TRASH-025 — delete : un message PENDING vers le stockage, clés inutilisées seules, aggregate_id 0")
  void delete() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.card SET description = ? WHERE id = ?",
        "<p><img src=\"/uploads/" + CITED + "\"></p>",
        T5Fixture.CARD_TRASHED);
    Launched r = launch(list(USED, ORPHAN, CITED, ORPHAN_2), "--board.unused-files=delete");
    assertThat(r.code()).as(r.stderr()).isEqualTo(OptionalInt.of(0));
    assertThat(r.stdout())
        .contains("fichiers.utilises=5\n", "fichiers.inutilises=2\n")
        .endsWith("fichiers.envoyes=2\n");
    assertNoName(r);
    assertThat(releasedKeys()).containsExactly(ORPHAN, ORPHAN_2);
    Map<String, Object> message = messages().getFirst();
    assertThat(message.get("type")).isEqualTo("StorageKeysReleased");
    assertThat(message.get("destination")).isEqualTo("symfony-storage");
    assertThat(message.get("status")).isEqualTo("PENDING");
    assertThat(((Number) message.get("aggregate_id")).intValue()).isZero();
  }

  @Test
  @DisplayName(
      "SC-TRASH-025 — base d'une autre installation (aucun fichier connu) : refus, code 2, rien écrit ; confirmation exacte : accepté")
  void foreignBucket() {
    String input = list(List.of(), ORPHAN, ORPHAN_2);
    Launched refused = launch(input, "--board.unused-files=delete");
    assertThat(refused.code()).isEqualTo(OptionalInt.of(2));
    assertThat(refused.stdout())
        .contains("fichiers.confirmation-requise=1\n")
        .endsWith("fichiers.refus=confirmation-requise\n");
    Launched mismatch =
        launch(input, "--board.unused-files=delete", "--board.unused-files.confirm=1");
    assertThat(mismatch.code()).isEqualTo(OptionalInt.of(2));
    assertThat(mismatch.stdout()).endsWith("fichiers.refus=confirmation-differente\n");
    assertThat(messages()).isEmpty();
    Launched accepted =
        launch(input, "--board.unused-files=delete", "--board.unused-files.confirm=2");
    assertThat(accepted.code()).isEqualTo(OptionalInt.of(0));
    assertThat(releasedKeys()).containsExactly(ORPHAN, ORPHAN_2);
  }

  @Test
  @DisplayName("SC-TRASH-024 — liste tronquée ou vide : code 1, rien écrit, même avec delete")
  void truncated() {
    String whole = list(USED, ORPHAN);
    for (String input : List.of("", whole.substring(0, whole.indexOf("fin")))) {
      Launched r = launch(input, "--board.unused-files=delete");
      assertThat(r.code()).isEqualTo(OptionalInt.of(1));
      assertThat(r.stdout()).isEqualTo("fichiers.refus=liste-incomplete\n");
    }
    assertThat(messages()).isEmpty();
  }

  @Test
  @DisplayName("SC-TRASH-024 — option mal remplie : code 1, rien écrit")
  void badOptions() {
    String input = list(USED, ORPHAN);
    for (String[] options :
        List.of(
            new String[] {"--board.unused-files"},
            new String[] {"--board.unused-files=supprimer"},
            new String[] {"--board.unused-files=count", "--board.unused-files.confirm=1"},
            new String[] {"--board.unused-files=delete", "--board.unused-files.confirm=tous"},
            new String[] {"--board.unused-files=delete", "--board.unused-files.confirm"})) {
      Launched r = launch(input, options);
      assertThat(r.code()).as(String.join(" ", options)).isEqualTo(OptionalInt.of(1));
      assertThat(r.stdout()).isEqualTo("fichiers.refus=option-invalide\n");
    }
    assertThat(messages()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-024 — le contexte de la commande n'a aucun planificateur (ni relais, ni purge), même purge activée")
  void noScheduler() {
    SpringApplication app = new SpringApplication(BoardServiceApplication.class);
    app.setWebApplicationType(WebApplicationType.NONE);
    try (ConfigurableApplicationContext context =
        app.run(arguments("--board.unused-files=count", "--board.purge.enabled=true"))) {
      assertThat(
              context.containsBean(
                  "org.springframework.context.annotation.internalScheduledAnnotationProcessor"))
          .isFalse();
    }
  }
}
