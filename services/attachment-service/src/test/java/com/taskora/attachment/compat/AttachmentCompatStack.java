package com.taskora.attachment.compat;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pile jetable de compatibilité d'attachment-service ({@code taskora-att-t0-compat}, exécutée par
 * Manuel, A-ATT-9) : URLs par propriétés système ({@code compat.*}), comptes inscrits par Symfony,
 * secrets lus dans l'environnement du job (jamais écrits dans le dépôt).
 */
final class AttachmentCompatStack {
  static final String SYMFONY = System.getProperty("compat.symfony.url", "http://localhost:8081");
  static final String WEB = System.getProperty("compat.web.url", "http://localhost:8080");
  static final String CLAIM = System.getProperty("compat.claim.url", "http://localhost:8088");
  static final String ATTACHMENT =
      System.getProperty("compat.attachment.url", "http://localhost:8084");
  static final String DRIVER = System.getProperty("compat.storage.driver", "s3");
  static final String MARKER = "X-Taskora-Backend";
  static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String PASSWORD = "motdepasse-compat-" + UUID.randomUUID();

  private AttachmentCompatStack() {}

  /** Compte inscrit par Symfony. */
  record Account(int id, String email, String token) {}

  static Account register(String name) {
    String email = "att-compat-" + UUID.randomUUID() + "@exemple.test";
    Response r =
        given()
            .baseUri(SYMFONY)
            .contentType("application/json")
            .body(
                "{\"name\":\""
                    + name
                    + "\",\"email\":\""
                    + email
                    + "\",\"password\":\""
                    + PASSWORD
                    + "\"}")
            .post("/api/auth/register");
    assertThat(r.statusCode()).as("inscription : %s", r.asString()).isEqualTo(201);
    JsonNode b = JSON.readTree(r.asString());
    return new Account(b.get("user").get("id").asInt(), email, b.get("token").asString());
  }

  static RequestSpecification as(String base, Account a) {
    RequestSpecification spec =
        given().baseUri(base).urlEncodingEnabled(false).redirects().follow(false);
    return a == null ? spec : spec.header("Authorization", "Bearer " + a.token());
  }

  static JsonNode json(Response r) {
    String s = r.asString();
    return s == null || s.isEmpty() ? null : JSON.readTree(s);
  }

  /** Secret d'un appelant interne (variable d'environnement du job), ou échec explicite. */
  static String secret(String variable) {
    String v = System.getenv(variable);
    assertThat(v).as("variable %s absente de l'environnement du job compat", variable).isNotBlank();
    return v;
  }

  /** Carte créée par Symfony (tableau, liste, carte) ; rend son identifiant. */
  static int card(Account a) {
    int board =
        json(as(SYMFONY, a)
                .contentType("application/json")
                .body("{\"title\":\"PJ compat\"}")
                .post("/api/boards"))
            .get("id")
            .asInt();
    int list =
        json(as(SYMFONY, a)
                .contentType("application/json")
                .body("{\"title\":\"Liste\"}")
                .post("/api/boards/" + board + "/lists"))
            .get("id")
            .asInt();
    return json(as(SYMFONY, a)
            .contentType("application/json")
            .body("{\"title\":\"Carte\"}")
            .post("/api/lists/" + list + "/cards"))
        .get("id")
        .asInt();
  }
}
