package com.taskora.notification.support;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base des tests web de T1 : service complet sur un port aléatoire (vrais en-têtes HTTP), MariaDB
 * Testcontainers (compte {@code notification}), clé publique JWT de {@link Jwt}, compteur SQL de
 * {@link SqlInstrumentation}, marqueur de routage actif. Le {@code @DynamicPropertySource} est
 * déclaré ici : toutes les classes web de T1 partagent un seul contexte Spring (un seul pool de
 * connexions).
 */
@Import(SqlInstrumentation.class)
public abstract class NotificationWebTestBase extends NotificationContextTestBase {
  public static final String HOST = "taskora.exemple.test";
  public static final String NOT_FOUND = "{\"error\":\"Ressource introuvable.\"}";
  protected static final JsonMapper JSON = JsonMapper.builder().build();

  @LocalServerPort protected int port;

  @DynamicPropertySource
  static void webProperties(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> overrides =
        Map.of(
            "JWT_PUBLIC_KEY_PATH", Jwt::publicKeyPath, "NOTIFICATION_ROUTING_MARKER", () -> "on");
    registerProperties(r, overrides);
  }

  @BeforeEach
  void resetCounters() {
    SqlInstrumentation.reset();
  }

  /** Requête sans jeton ; cible brute (aucun encodage supplémentaire). */
  protected RequestSpecification http() {
    return given()
        .baseUri("http://localhost")
        .port(port)
        .urlEncodingEnabled(false)
        .redirects()
        .follow(false)
        .header("Host", HOST);
  }

  /** Requête authentifiée par le jeton Symfony du compte. */
  protected RequestSpecification as(int userId) {
    return http().header("Authorization", "Bearer " + NotifData.token(userId));
  }

  protected Response get(int userId, String path) {
    return as(userId).get(path);
  }

  protected Response post(int userId, String path) {
    return as(userId).post(path);
  }

  protected Response delete(int userId, String path) {
    return as(userId).delete(path);
  }

  protected static JsonNode json(Response r) {
    return JSON.readTree(r.asString());
  }

  /** Corps JSON d'une réponse 200 ; échoue d'abord sur le statut (message lisible). */
  protected static JsonNode jsonOk(Response r) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(200);
    return JSON.readTree(r.asString());
  }
}
