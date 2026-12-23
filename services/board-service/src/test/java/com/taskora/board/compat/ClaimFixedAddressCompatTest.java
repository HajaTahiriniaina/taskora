package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.WEB;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * U14 (phase-3-board-workorder-t0-t1.md §14.1, §14.3 U14-T2, F1–F6) — adresse fixe du claim des
 * invitations : identity appelle toujours {@code http://web:8088} ; nginx relaie {@code POST
 * /internal/invitations/claim}, et lui seul, vers l'amont de T1 ({@code
 * -Dcompat.board.t1=api|board}). Le secret d'identity est {@code INTERNAL_SECRET_IDENTITY_TO_BOARD}
 * quelle que soit la destination. Écoute publique : {@code /internal/**} → 404 JSON de nginx.
 *
 * <p>Propriétés : {@code compat.claim.url} (écoute 8088 publiée sur 127.0.0.1 par {@code
 * docker-compose.board-dev.yml}), {@code compat.board.t1}, {@code compat.web.url}. Stack jetable
 * avec {@code IDENTITY_UPSTREAM=identity:8080} (job board-compat).
 */
@Tag("compat")
class ClaimFixedAddressCompatTest {
  private static final String CLAIM_URL =
      System.getProperty("compat.claim.url", "http://localhost:8088");
  private static final boolean T1_ON_BOARD =
      "board".equals(System.getProperty("compat.board.t1", "api"));
  private static final String MARKER = "X-Taskora-Backend";
  private static final String CLAIM = "/internal/invitations/claim";
  private static final String NGINX_404 = "{\"error\":\"Ressource introuvable.\"}";

  static Account alice;

  @BeforeAll
  static void accounts() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Adresse Fixe");
  }

  private static String randomSecret() {
    byte[] b = new byte[24];
    new SecureRandom().nextBytes(b);
    return "aleatoire-" + HexFormat.of().formatHex(b);
  }

  private static Response claim(String base, String secret, String body) {
    RequestSpecification spec =
        given().baseUri(base).urlEncodingEnabled(false).contentType("application/json").body(body);
    if (secret != null) {
      spec = spec.header("X-Internal-Secret", secret);
    }
    return spec.post(CLAIM);
  }

  /** Corps valide pour un compte existant (ici sans invitation en attente). */
  private static String body(Account a) {
    return "{\"eventId\":\""
        + UUID.randomUUID()
        + "\",\"userId\":"
        + a.id()
        + ",\"email\":\""
        + a.email()
        + "\"}";
  }

  private static void assertNginx404(Response r, String label) {
    assertThat(r.statusCode()).as("%s : statut", label).isEqualTo(404);
    assertThat(r.getHeader(MARKER)).as("%s : jamais relayé", label).isNull();
    assertThat(String.valueOf(json(r))).as("%s : corps JSON de nginx", label).isEqualTo(NGINX_404);
  }

  @Test
  @DisplayName(
      "U14 F1 — inscription réelle par identity (WEB /api/auth/register) : l'invité est membre en ≤ 15 s")
  void identityClaimsThroughFixedAddress() {
    String email = CompatStack.uniqueEmail("invite-u14");
    int board =
        json(send(WEB, alice, "POST", "/api/boards", "{\"title\":\"Adresse fixe\"}"))
            .get("id")
            .asInt();
    assertThat(
            send(
                    WEB,
                    alice,
                    "POST",
                    "/api/boards/" + board + "/members",
                    "{\"email\":\"" + email + "\"}")
                .statusCode())
        .as("invitation d'un e-mail inconnu")
        .isEqualTo(202);
    Response reg =
        given()
            .baseUri(WEB)
            .contentType("application/json")
            .body(
                "{\"name\":\"Invité U14\",\"email\":\""
                    + email
                    + "\",\"password\":\""
                    + CompatStack.PASSWORD
                    + "\"}")
            .post("/api/auth/register");
    assertThat(reg.statusCode()).as("inscription par identity").isEqualTo(201);
    await()
        .atMost(Duration.ofSeconds(15))
        .pollInterval(Duration.ofMillis(500))
        .untilAsserted(() -> {
          JsonNode members =
              json(send(WEB, alice, "GET", "/api/boards/" + board, null)).get("members");
          assertThat(members).isNotNull();
          assertThat(members.valueStream().map(m -> m.get("email").asString()).toList())
              .contains(email);
        });
  }

  @Test
  @DisplayName(
      "U14 F2 — claim par l'adresse fixe avec INTERNAL_SECRET_IDENTITY_TO_BOARD → 200 claimed 0 ; marqueur ssi T1 sur board")
  void claimRoutedToT1Upstream() {
    Response r =
        claim(CLAIM_URL, CompatStack.secret("INTERNAL_SECRET_IDENTITY_TO_BOARD"), body(alice));
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(String.valueOf(json(r))).isEqualTo("{\"claimed\":0,\"boardIds\":[]}");
    assertThat(r.getHeader(MARKER)).isEqualTo(T1_ON_BOARD ? "board" : null);
  }

  @Test
  @DisplayName(
      "U14 F3 — RB3 : INTERNAL_API_SECRET par l'adresse fixe → 401 si T1 sur board, accepté (200) si T1 sur Symfony")
  void apiSecretDependsOnUpstream() {
    Response r = claim(CLAIM_URL, CompatStack.secret("INTERNAL_API_SECRET"), body(alice));
    if (T1_ON_BOARD) {
      assertThat(r.statusCode()).isEqualTo(401);
      assertThat(String.valueOf(json(r))).isEqualTo("{\"error\":\"Accès interne refusé.\"}");
    } else {
      assertThat(r.statusCode()).isNotEqualTo(401).isEqualTo(200);
    }
  }

  @Test
  @DisplayName(
      "U14 F4 — INTERNAL_SECRET_BOARD_TO_SYMFONY, secret aléatoire ou absent → 401, quelle que soit la passe")
  void otherSecretsRefused() {
    String body = body(alice);
    for (String[] c :
        new String[][] {
          {
            "INTERNAL_SECRET_BOARD_TO_SYMFONY",
            CompatStack.secret("INTERNAL_SECRET_BOARD_TO_SYMFONY")
          },
          {"aléatoire", randomSecret()},
          {"absent", null}
        }) {
      Response r = claim(CLAIM_URL, c[1], body);
      assertThat(r.statusCode()).as(c[0]).isEqualTo(401);
      assertThat(String.valueOf(json(r)))
          .as(c[0])
          .isEqualTo("{\"error\":\"Accès interne refusé.\"}");
    }
  }

  @Test
  @DisplayName(
      "U14 F5 — écoute 8088 : tout autre chemin → 404 JSON de nginx, sans relais ni marqueur")
  void internalListenerRefusesEverythingElse() {
    String secret = CompatStack.secret("INTERNAL_SECRET_IDENTITY_TO_BOARD");
    for (String[] r :
        List.of(
            new String[] {"GET", "/"},
            new String[] {"GET", "/api/boards"},
            new String[] {"POST", CLAIM + "/"},
            new String[] {"GET", "/actuator/health"})) {
      Response resp =
          given()
              .baseUri(CLAIM_URL)
              .urlEncodingEnabled(false)
              .contentType("application/json")
              .header("X-Internal-Secret", secret)
              .body("{}")
              .request(r[0], r[1]);
      assertNginx404(resp, r[0] + " " + r[1]);
    }
    // T3 : relayé à l'amont T3, qui refuse le secret du claim.
    Response relayed =
        given()
            .baseUri(CLAIM_URL)
            .contentType("application/json")
            .header("X-Internal-Secret", secret)
            .body("{}")
            .post("/internal/notifications");
    assertThat(relayed.statusCode()).as(relayed.asString()).isEqualTo(401);
    assertThat(String.valueOf(json(relayed))).isEqualTo("{\"error\":\"Accès interne refusé.\"}");
  }

  @Test
  @DisplayName(
      "U14 F6 — écoute publique : /internal/** → 404 JSON de nginx, jamais relayé ; /api/internal/… → 404")
  void publicListenerRefusesInternal() {
    String secret = CompatStack.secret("INTERNAL_SECRET_IDENTITY_TO_BOARD");
    for (String[] r :
        List.of(
            new String[] {"GET", CLAIM},
            new String[] {"POST", CLAIM},
            new String[] {"POST", "/internal/notifications"})) {
      Response resp =
          given()
              .baseUri(WEB)
              .urlEncodingEnabled(false)
              .contentType("application/json")
              .header("X-Internal-Secret", secret)
              .body("GET".equals(r[0]) ? "" : body(alice))
              .request(r[0], r[1]);
      assertNginx404(resp, r[0] + " " + r[1]);
    }
    Response api =
        given()
            .baseUri(WEB)
            .urlEncodingEnabled(false)
            .contentType("application/json")
            .header("X-Internal-Secret", secret)
            .body(body(alice))
            .post("/api" + CLAIM);
    assertThat(api.statusCode()).as("POST /api/internal/invitations/claim").isEqualTo(404);
    assertThat(api.getHeader(MARKER)).isNull();
  }
}
