package com.taskora.notification.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base de T3 : service complet, MariaDB Testcontainers, services push simulés, horloge figeable
 * ({@link PushT2TestConfig}), compteur SQL et sonde des envois ({@link T3Probe}). Le relais
 * planifié est désactivé par la propriété système de Surefire et Failsafe ({@code
 * notification.push.relay.enabled=false}) : les tests appellent les cas d'utilisation.
 *
 * <p>Le {@code @DynamicPropertySource} est déclaré par les sous-bases.
 */
// Un pool de 10 connexions par contexte : fermé après chaque classe (limite du serveur de test).
@DirtiesContext
@Import({SqlInstrumentation.class, PushT2TestConfig.class, T3Probe.class})
public abstract class T3TestBase extends NotificationContextTestBase {
  public static final String INTERNAL = "/internal/notifications";
  public static final String SECRET_HEADER = "X-Internal-Secret";
  public static final String DENIED = "{\"error\":\"Accès interne refusé.\"}";

  /** Instant figé des tests ; heure murale de Paris : 2026-12-20 11:15:30. */
  public static final Instant NOW = Instant.parse("2026-12-20T10:15:30Z");

  public static final int BOB = NotifData.BOB;
  public static final int CARLA = NotifData.CARLA;
  public static final int ALICE = NotifData.ALICE;

  protected static final JsonMapper JSON = JsonMapper.builder().build();
  protected static final Browser BROWSER = Browser.create();

  @LocalServerPort protected int port;
  @Autowired protected ApplicationContext context;

  protected static void registerT3(
      DynamicPropertyRegistry r, Map<String, Supplier<Object>> overrides) {
    Map<String, Supplier<Object>> values = new LinkedHashMap<>();
    values.put("JWT_PUBLIC_KEY_PATH", Jwt::publicKeyPath);
    values.putAll(overrides);
    registerProperties(r, values);
  }

  @BeforeEach
  void t3World() {
    PushT2TestConfig.reset();
    wipe();
    NotifData.world();
    PushServiceSimulator.SERVER.resetAll();
    T3Probe.reset();
    SqlInstrumentation.reset();
  }

  @AfterEach
  void t3Cleanup() {
    PushT2TestConfig.reset();
    wipe();
  }

  private static void wipe() {
    NotifData.exec(
        "DELETE FROM taskora.notification",
        "DELETE FROM taskora.push_subscription",
        "DELETE FROM taskora.internal_event_receipt",
        "DELETE FROM notification.push_delivery",
        "DELETE FROM notification.scheduler_lock");
  }

  // ------------------------------------------------------------------ HTTP

  protected RequestSpecification http() {
    return given()
        .baseUri("http://localhost")
        .port(port)
        .urlEncodingEnabled(false)
        .redirects()
        .follow(false);
  }

  /** POST du corps brut avec le secret donné (nul : sans en-tête). */
  protected Response postInternal(String secret, byte[] body) {
    RequestSpecification spec = http().contentType("application/json");
    if (secret != null) {
      spec = spec.header(SECRET_HEADER, secret);
    }
    if (body != null) {
      spec = spec.body(body);
    }
    return spec.post(INTERNAL);
  }

  protected Response create(String body) {
    return postInternal(Sentinels.INTERNAL_SECRET, body.getBytes(StandardCharsets.UTF_8));
  }

  protected static void assertCreated(Response r, int created) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(200);
    assertThat(r.asString()).isEqualTo("{\"created\":" + created + "}");
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
  }

  /** Corps NotificationRequested ; valeurs par défaut : commentaire d'Alice sur la carte 9601. */
  protected static Map<String, Object> requested(Object... recipients) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("eventId", UUID.randomUUID().toString());
    body.put("type", "card_comment");
    body.put("actorId", ALICE);
    body.put("recipientIds", List.of(recipients));
    body.put("message", "Salut /é");
    body.put("boardId", NotifData.BOARD);
    body.put("cardId", NotifData.CARD);
    return body;
  }

  protected static String json(Object value) {
    return JSON.writeValueAsString(value);
  }

  // ------------------------------------------------------------------ données

  protected static List<Map<String, Object>> notifications() {
    return NotificationDatabase.query(
        "SELECT recipient_id, actor_id, type, message, board_id, card_id, is_read,"
            + " DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS created_at"
            + " FROM taskora.notification ORDER BY id");
  }

  protected static List<Map<String, Object>> receipts() {
    return NotificationDatabase.query(
        "SELECT event_id, type, DATE_FORMAT(received_at, '%Y-%m-%d %H:%i:%s') AS received_at"
            + " FROM taskora.internal_event_receipt ORDER BY event_id");
  }

  /** Lignes de la file, instants rendus en texte UTC à la microseconde. */
  protected static List<Map<String, Object>> deliveries() {
    return NotificationDatabase.query(
        "SELECT id, delivery_id, user_id, subscription_id, CAST(payload AS CHAR) AS payload, status,"
            + " attempts, CAST(available_at AS CHAR) AS available_at,"
            + " CAST(created_at AS CHAR) AS created_at, CAST(expires_at AS CHAR) AS expires_at,"
            + " last_error FROM notification.push_delivery ORDER BY id");
  }

  /** Instant d'une colonne DATETIME(6) UTC rendue en texte. */
  protected static Instant utc(Object text) {
    return LocalDateTime.parse(((String) text).replace(' ', 'T')).toInstant(ZoneOffset.UTC);
  }

  protected static String sql(Instant instant) {
    return "'"
        + LocalDateTime.ofInstant(instant, ZoneOffset.UTC).toString().replace('T', ' ')
        + "'";
  }

  /** Insère une ligne de file ; {@code subscriptionId} nul : tous les appareils du compte. */
  protected static long delivery(
      int userId,
      Integer subscriptionId,
      String payload,
      String status,
      int attempts,
      Instant availableAt,
      Instant createdAt,
      Instant expiresAt) {
    String id = UUID.randomUUID().toString();
    NotifData.exec(
        "INSERT INTO notification.push_delivery (delivery_id, user_id, subscription_id, payload,"
            + " status, attempts, available_at, created_at, expires_at) VALUES ('"
            + id
            + "', "
            + userId
            + ", "
            + (subscriptionId == null ? "NULL" : subscriptionId)
            + ", "
            + NotifData.lit(payload)
            + ", '"
            + status
            + "', "
            + attempts
            + ", "
            + sql(availableAt)
            + ", "
            + sql(createdAt)
            + ", "
            + sql(expiresAt)
            + ")");
    return NotificationDatabase.count(
        "SELECT id FROM notification.push_delivery WHERE delivery_id = ?", id);
  }

  /** Ligne PENDING créée et due à {@link #NOW}, expirant 24 h plus tard. */
  protected static long due(int userId, Integer subscriptionId, String payload) {
    return delivery(
        userId, subscriptionId, payload, "PENDING", 0, NOW, NOW, NOW.plusSeconds(86_400));
  }

  protected static Map<String, Object> row(long id) {
    return deliveries().stream()
        .filter(r -> ((Number) r.get("id")).longValue() == id)
        .findFirst()
        .orElseThrow();
  }

  public static String endpoint(String host, String name) {
    return "https://" + host + "/fcm/send/" + name;
  }

  protected static String fcm(String name) {
    return endpoint(PushServiceSimulator.FCM, name);
  }

  /** Abonnement écrit comme Symfony, avec les clés de {@link #BROWSER}. */
  protected static void device(int id, int userId, String endpoint) {
    NotifData.exec(
        "INSERT INTO taskora.push_subscription (id, kind, endpoint, endpoint_hash, p256dh, auth,"
            + " device, created_at, last_success_at, user_id) VALUES ("
            + id
            + ", 'web', "
            + NotifData.lit(endpoint)
            + ", '"
            + sha256(endpoint)
            + "', "
            + NotifData.lit(BROWSER.p256dh())
            + ", "
            + NotifData.lit(BROWSER.auth())
            + ", 'Appareil', '2026-12-01 10:00:00', NULL, "
            + userId
            + ")");
  }

  protected static boolean deviceExists(int id) {
    return NotificationDatabase.count(
            "SELECT COUNT(*) FROM taskora.push_subscription WHERE id = ?", id)
        == 1;
  }

  protected static String sha256(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  protected static void stub(int status) {
    PushServiceSimulator.SERVER.stubFor(
        WireMock.post(anyUrl()).willReturn(aResponse().withStatus(status)));
  }

  protected static void stubSlow(int status, int millis) {
    PushServiceSimulator.SERVER.stubFor(
        WireMock.post(anyUrl()).willReturn(aResponse().withStatus(status).withFixedDelay(millis)));
  }

  protected static List<LoggedRequest> pushRequests() {
    return PushServiceSimulator.SERVER.findAll(anyRequestedFor(anyUrl()));
  }

  /** Texte en clair d'une bannière reçue par le service push simulé. */
  protected static String banner(LoggedRequest request) {
    return new String(BROWSER.decrypt(request.getBody()).payload(), StandardCharsets.UTF_8);
  }
}
