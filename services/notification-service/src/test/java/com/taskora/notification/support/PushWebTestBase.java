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
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base des tests web de T2 : service complet sur un port aléatoire, MariaDB Testcontainers, service
 * push simulé ({@link PushT2TestConfig}), compteur SQL, comptes de {@link NotifData}. La table
 * {@code push_subscription} est vidée avant et après chaque test ; les identifiants insérés
 * explicitement restent petits (aucun {@code AUTO_INCREMENT} près de {@code Integer.MAX_VALUE}).
 *
 * <p>Le {@code @DynamicPropertySource} est déclaré par {@link PushConfiguredTestBase} (clés VAPID
 * de test) et {@link PushUnconfiguredTestBase} (VAPID vides).
 */
@Import({SqlInstrumentation.class, PushT2TestConfig.class})
public abstract class PushWebTestBase extends NotificationContextTestBase {
  public static final String HOST = "taskora.exemple.test";
  public static final String PUSH = "/api/push";
  public static final String SUBSCRIPTIONS = "/api/push/subscriptions";
  public static final String TEST = "/api/push/test";
  public static final String DEVICES = "/api/push/devices/";

  public static final String ENDPOINT_MESSAGE =
      "Service de notification du navigateur non reconnu.";
  public static final String KEYS_MESSAGE = "Clés de notification invalides.";
  public static final String JSON_MESSAGE = "JSON invalide.";
  public static final String DEVICE_NOT_FOUND = "Appareil introuvable.";
  public static final String NOT_SUBSCRIBED = "Ce navigateur n’est pas abonné aux notifications.";
  public static final String REFUSED_MESSAGE =
      "Le service de notification du navigateur a refusé le message.";

  public static final int BOB = NotifData.BOB;
  public static final int ALICE = NotifData.ALICE;

  protected static final JsonMapper JSON = JsonMapper.builder().build();
  protected static final Browser BROWSER = Browser.create();

  @LocalServerPort protected int port;

  protected static void registerWeb(
      DynamicPropertyRegistry r, Map<String, Supplier<Object>> overrides) {
    Map<String, Supplier<Object>> values = new LinkedHashMap<>();
    values.put("JWT_PUBLIC_KEY_PATH", Jwt::publicKeyPath);
    values.put("NOTIFICATION_ROUTING_MARKER", () -> "on");
    values.putAll(overrides);
    registerProperties(r, values);
  }

  @BeforeEach
  void pushWorld() {
    PushT2TestConfig.reset();
    NotifData.world();
    NotifData.exec("DELETE FROM taskora.push_subscription");
    PushServiceSimulator.SERVER.resetAll();
    PushServiceSimulator.RESOLVED.clear();
    SqlInstrumentation.reset();
  }

  @AfterEach
  void pushCleanup() {
    PushT2TestConfig.reset();
    NotifData.exec("DELETE FROM taskora.push_subscription");
  }

  // ------------------------------------------------------------------ requêtes HTTP

  protected RequestSpecification http() {
    return given()
        .baseUri("http://localhost")
        .port(port)
        .urlEncodingEnabled(false)
        .redirects()
        .follow(false)
        .header("Host", HOST);
  }

  protected RequestSpecification as(int userId) {
    return http().header("Authorization", "Bearer " + NotifData.token(userId));
  }

  /** Requête avec un corps brut (octets UTF-8) ; corps nul : aucun corps. */
  protected Response send(int userId, String method, String path, String body) {
    RequestSpecification spec = as(userId);
    if (body != null) {
      spec = spec.contentType("application/json").body(body.getBytes(StandardCharsets.UTF_8));
    }
    return spec.request(method, path);
  }

  protected Response config(int userId) {
    return as(userId).get(PUSH);
  }

  protected Response subscribe(int userId, String body) {
    return send(userId, "POST", SUBSCRIPTIONS, body);
  }

  protected Response unsubscribe(int userId, String body) {
    return send(userId, "DELETE", SUBSCRIPTIONS, body);
  }

  protected Response remove(int userId, String id) {
    return as(userId).delete(DEVICES + id);
  }

  protected Response test(int userId, String endpoint) {
    return send(userId, "POST", TEST, endpointBody(endpoint));
  }

  /** Précondition des tests dont les autres assertions seraient vraies sans aucune route. */
  protected void assertPushIsServed() {
    Response r = config(BOB);
    assertThat(r.statusCode()).as("GET /api/push est servi : %s", r.asString()).isEqualTo(200);
  }

  protected static void assertError(Response r, int status, String message) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(status);
    assertThat(JSON.readTree(r.asString())).isEqualTo(JSON.valueToTree(Map.of("error", message)));
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
  }

  protected static int idOf(Response r) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(201);
    JsonNode body = JSON.readTree(r.asString());
    assertThat(ContractSchema.violations("IdOnly", body)).isEmpty();
    return body.get("id").asInt();
  }

  protected static JsonNode jsonOk(Response r) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(200);
    return JSON.readTree(r.asString());
  }

  // ------------------------------------------------------------------ corps de requête

  protected static String fcm(String name) {
    return "https://" + PushServiceSimulator.FCM + "/fcm/send/" + name;
  }

  protected static String endpointBody(Object endpoint) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("endpoint", endpoint);
    return JSON.writeValueAsString(body);
  }

  protected static String subscription(Object endpoint) {
    return subscription(endpoint, BROWSER.p256dh(), BROWSER.auth(), "Firefox de test");
  }

  protected static String subscription(Object endpoint, Object p256dh, Object auth, Object device) {
    Map<String, Object> keys = new LinkedHashMap<>();
    keys.put("p256dh", p256dh);
    keys.put("auth", auth);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("endpoint", endpoint);
    body.put("keys", keys);
    body.put("device", device);
    return JSON.writeValueAsString(body);
  }

  // ------------------------------------------------------------------ données

  /** SHA-256 hexadécimal minuscule, calculé indépendamment du code de production. */
  protected static String sha256(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Ligne écrite comme Symfony, avec les clés de {@link #BROWSER}. */
  protected static void device(int id, int userId, String endpoint, String createdAt) {
    device(id, userId, endpoint, BROWSER.p256dh(), BROWSER.auth(), "Appareil " + id, createdAt);
  }

  protected static void device(
      int id,
      int userId,
      String endpoint,
      String p256dh,
      String auth,
      String label,
      String createdAt) {
    NotifData.exec(
        "INSERT INTO taskora.push_subscription (id, kind, endpoint, endpoint_hash, p256dh, auth,"
            + " device, created_at, last_success_at, user_id) VALUES ("
            + id
            + ", 'web', "
            + NotifData.lit(endpoint)
            + ", '"
            + sha256(endpoint)
            + "', "
            + NotifData.lit(p256dh)
            + ", "
            + NotifData.lit(auth)
            + ", "
            + NotifData.lit(label)
            + ", '"
            + createdAt
            + "', NULL, "
            + userId
            + ")");
  }

  /** Lignes de {@code push_subscription}, dates rendues en texte. */
  protected static List<Map<String, Object>> rows() {
    return NotificationDatabase.query(
        "SELECT id, kind, endpoint, endpoint_hash, p256dh, auth, device,"
            + " DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS created_at,"
            + " DATE_FORMAT(last_success_at, '%Y-%m-%d %H:%i:%s') AS last_success_at, user_id"
            + " FROM taskora.push_subscription ORDER BY id");
  }

  protected static boolean exists(int id) {
    return NotificationDatabase.count(
            "SELECT COUNT(*) FROM taskora.push_subscription WHERE id = ?", id)
        == 1;
  }

  /** Requêtes SQL du service qui citent {@code push_subscription} depuis le dernier reset. */
  protected static List<String> pushStatements() {
    return SqlInstrumentation.statements().stream()
        .filter(s -> s.toLowerCase(Locale.ROOT).contains("push_subscription"))
        .toList();
  }

  // ------------------------------------------------------------------ service push simulé

  protected static void stub(int status) {
    PushServiceSimulator.SERVER.stubFor(
        WireMock.post(anyUrl()).willReturn(aResponse().withStatus(status)));
  }

  protected static List<LoggedRequest> pushRequests() {
    return PushServiceSimulator.SERVER.findAll(anyRequestedFor(anyUrl()));
  }
}
