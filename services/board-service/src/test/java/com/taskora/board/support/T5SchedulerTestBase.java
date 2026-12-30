package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.BoardServiceApplication;
import com.taskora.board.adapter.in.scheduling.TrashPurgeScheduler;
import com.taskora.board.application.port.in.TrashPurgePassReport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base des tests de la purge planifiée (SC-TRASH-008, SC-TRASH-012) : board-service avec {@code
 * board.purge.enabled=true}, un fichier d'interrupteur temporaire ({@link #setSwitch}), un tic
 * automatique à 24 h (les tests appellent {@link TrashPurgeScheduler#tick()} à la main avec
 * l'horloge injectée), {@code first-delay=PT5M} et {@code interval=PT6H}.
 *
 * <p>Ne dérive pas de {@link ApiTestBase} : celle-ci fixe {@code board.purge.enabled=false} par une
 * propriété dynamique, qu'une sous-classe ne peut pas surcharger (Spring traite la classe de base
 * après la sous-classe). La cadence est un état du contexte : {@code AFTER_EACH_TEST_METHOD}
 * garantit qu'elle démarre à {@link Fixture#NOW} pour chaque test.
 */
@SpringBootTest(
    classes = BoardServiceApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestClockConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
public abstract class T5SchedulerTestBase {
  protected static final MutableClock CLOCK = TestClockConfig.CLOCK;
  protected static final Duration FIRST_DELAY = Duration.ofMinutes(5);
  protected static final Duration INTERVAL = Duration.ofHours(6);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final TokenVectors TOKENS = TokenVectors.shared();
  private static final Path SWITCH_FILE = newSwitchFile();

  @Autowired protected ApplicationContext context;

  private static Path newSwitchFile() {
    try {
      Path dir = Files.createTempDirectory("t5-switch");
      dir.toFile().deleteOnExit();
      Path f = dir.resolve("upstreams.conf");
      f.toFile().deleteOnExit();
      return f;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void schedulerProperties(DynamicPropertyRegistry r) {
    BoardDatabase.register(r);
    r.add("board.jwt.public-key-path", () -> TOKENS.publicPem().toString());
    r.add("board.internal.identity-to-board-secret", () -> ApiTestBase.IDENTITY_TO_BOARD_SECRET);
    r.add("NOTIFICATION_INTERNAL_URL", SymfonyStub::baseUrl);
    r.add("INTERNAL_SECRET_BOARD_TO_NOTIFICATION", () -> ApiTestBase.BOARD_TO_SYMFONY_SECRET);
    r.add("STORAGE_INTERNAL_URL", SymfonyStub::baseUrl);
    r.add("INTERNAL_SECRET_BOARD_TO_ATTACHMENT", () -> ApiTestBase.BOARD_TO_ATTACHMENT_SECRET);
    r.add("board.legacy.schema", () -> "taskora");
    r.add("board.legacy.zone", () -> "Europe/Paris");
    r.add("board.outbox.relay.enabled", () -> "false");
    r.add("board.routing.marker", () -> "false");
    r.add("board.purge.enabled", () -> "true");
    r.add("board.purge.switch-file", SWITCH_FILE::toString);
    r.add("board.purge.tick", () -> "PT24H");
    r.add("board.purge.first-delay", () -> "PT5M");
    r.add("board.purge.interval", () -> "PT6H");
  }

  @BeforeAll
  static void clockAtStart() {
    CLOCK.set(Fixture.NOW);
  }

  @BeforeEach
  void loadWorld() {
    CLOCK.set(Fixture.NOW);
    BoardDatabase.loadReference();
    T5Fixture.load();
    BoardDatabase.rootExecute("DELETE FROM board.scheduler_lock");
    SymfonyStub.reset();
    setSwitch("board");
  }

  @AfterEach
  void restoreClock() {
    CLOCK.set(Fixture.NOW);
  }

  @AfterAll
  static void closeRootPool() {
    BoardDatabase.closeRootPool();
  }

  // ------------------------------------------------------------------ interrupteur

  /** Écrit le fichier d'amonts : la ligne de l'interrupteur et une ligne voisine. */
  protected static void setSwitch(String owner) {
    writeSwitchFile(
        "map \"\" $board_t1_upstream { default \"api\"; }\n"
            + "map \"\" $trash_purge_owner { default \""
            + owner
            + "\"; }\n");
  }

  protected static void writeSwitchFile(String content) {
    try {
      Files.writeString(SWITCH_FILE, content);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  protected static void deleteSwitchFile() {
    try {
      Files.deleteIfExists(SWITCH_FILE);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  // ------------------------------------------------------------------ passes

  protected TrashPurgeScheduler scheduler() {
    TrashPurgeScheduler s = context.getBeanProvider(TrashPurgeScheduler.class).getIfAvailable();
    assertThat(s).as("bean TrashPurgeScheduler absent du contexte (BackCodeur)").isNotNull();
    return s;
  }

  /** Avance l'horloge de {@code d} puis joue un tic. */
  protected java.util.Optional<TrashPurgePassReport> tickAfter(Duration d) {
    CLOCK.advance(d);
    return scheduler().tick();
  }

  // ------------------------------------------------------------------ SQL

  protected static long count(String sql, Object... args) {
    return BoardDatabase.count(sql, args);
  }

  protected static List<Map<String, Object>> query(String sql, Object... args) {
    return BoardDatabase.query(sql, args);
  }

  protected static boolean exists(String table, long id) {
    return count("SELECT COUNT(*) FROM taskora.`" + table + "` WHERE id = ?", id) > 0;
  }

  protected static List<Map<String, Object>> outbox() {
    return query("SELECT * FROM board.outbox_message ORDER BY id");
  }

  protected static List<Map<String, Object>> heldEvents(String type) {
    return outbox().stream()
        .filter(m -> type.equals(m.get("type")) && "HELD".equals(m.get("status")))
        .toList();
  }

  protected static JsonNode payload(Map<String, Object> message) {
    return JSON.readTree(String.valueOf(message.get("payload")));
  }

  protected static List<String> storageKeys() {
    List<String> keys = new ArrayList<>();
    for (Map<String, Object> m : outbox()) {
      if ("symfony-storage".equals(m.get("destination"))) {
        payload(m).get("keys").forEach(k -> keys.add(k.asText()));
      }
    }
    return keys;
  }

  /** Rend échu (30 jours et une minute) un élément de la corbeille. */
  protected static void expire(String table, int id) {
    T5Fixture.trashedBeforeBound(table, id, 1);
  }
}
