package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Http.Resp;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/**
 * Base des tests web de T4 : {@link T2WebTestBase}, sonde de stockage {@link T4Storage}, appels des
 * trois endpoints internes avec le secret de board et corps exacts encodés comme Symfony.
 */
@Import(T4Storage.class)
public abstract class T4WebTestBase extends T2WebTestBase {
  public static final String SECRET = Sentinels.INTERNAL_SECRET;
  public static final String INSPECT = "/internal/storage/inspect";
  public static final String RELEASE = "/internal/storage/release";

  public static final String DENIED = "{\"error\":\"Acc\\u00e8s interne refus\\u00e9.\"}";
  public static final String KEYS_REQUIRED =
      "{\"error\":\"Le champ \\u0022keys\\u0022 est obligatoire.\"}";
  public static final String KEYS_INVALID =
      "{\"error\":\"Le champ \\u0022keys\\u0022 est invalide.\"}";
  public static final String EVENT_REQUIRED =
      "{\"error\":\"Le champ \\u0022eventId\\u0022 est obligatoire.\"}";
  public static final String EVENT_INVALID =
      "{\"error\":\"Le champ \\u0022eventId\\u0022 est invalide.\"}";

  @Autowired protected DataSource dataSource;

  @BeforeEach
  void resetT4Probe() {
    T4Storage.reset();
  }

  public static String thumbnailPath(Object id) {
    return "/internal/attachments/" + id + "/thumbnail";
  }

  /** {@code POST} avec le secret de board. */
  protected Resp internal(String target, String json) {
    return T4Http.send(
        port,
        "POST",
        target,
        json.getBytes(StandardCharsets.UTF_8),
        "X-Internal-Secret",
        SECRET,
        "Content-Type",
        "application/json");
  }

  protected static String json(List<String> keys) {
    return keys.stream()
        .map(k -> tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(k))
        .collect(Collectors.joining(",", "[", "]"));
  }

  protected Resp inspect(List<String> keys) {
    return internal(INSPECT, "{\"keys\":" + json(keys) + "}");
  }

  protected Resp release(String eventId, List<String> keys) {
    return internal(RELEASE, "{\"eventId\":\"" + eventId + "\",\"keys\":" + json(keys) + "}");
  }

  protected Resp ensure(Object id) {
    return internal(thumbnailPath(id), "");
  }

  protected static String newEventId() {
    return UUID.randomUUID().toString();
  }

  /** Reçus d'un événement (identifiant tel qu'enregistré, comparaison binaire). */
  protected static long receipts(String eventId) {
    return AttachmentDatabase.count(
        "SELECT COUNT(*) FROM attachment.internal_event_receipt WHERE BINARY event_id = ?",
        eventId);
  }

  protected static void assertReleased(Resp r, int released, int skipped) {
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.text()).isEqualTo("{\"released\":" + released + ",\"skipped\":" + skipped + "}");
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
  }

  protected int activeConnections() {
    try {
      return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }
}
