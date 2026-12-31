package com.taskora.identity.adapter.out.messaging;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.taskora.identity.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.identity.support.ApiTestBase;
import com.taskora.identity.support.MariaDbContainerSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** SC-IDENT-037 : l'outbox ne garde ni nom ni e-mail une fois l'inscription traitée (A11). */
class OutboxPersonalDataIT extends ApiTestBase {
  private static final String PATH = "/internal/invitations/claim";
  private static final String NAME = "Sentinelle-Nom-Initial";
  private static final String NEW_NAME = "Sentinelle-Nom-Change";
  private static final String EMAIL = "sentinelle-adresse@exemple.test";
  private static final String PASSWORD = "motdepasse";
  static final WireMockServer BOARD = new WireMockServer(wireMockConfig().dynamicPort());

  static {
    BOARD.start();
  }

  @Autowired DeliverPendingMessagesUseCase relay;

  @DynamicPropertySource
  static void board(DynamicPropertyRegistry r) {
    r.add("INVITATION_CLAIM_URL", BOARD::baseUrl);
  }

  @AfterAll
  static void stop() {
    BOARD.stop();
  }

  @BeforeEach
  void resetBoard() {
    BOARD.resetAll();
  }

  @Test
  @DisplayName(
      "SC-IDENT-037 — inscription, claims livrés, changement de nom : ni nom ni e-mail dans aucune colonne de l'outbox")
  void nothingPersonalLeft() throws Exception {
    boardAnswers(200);
    String token = registeredToken(NAME, EMAIL, PASSWORD);
    CLOCK.advance(Duration.ofSeconds(61));
    relay.deliverDue(20);
    assertThat(patchMe(token, "{\"name\":\"" + NEW_NAME + "\"}").getResponse().getStatus())
        .isEqualTo(200);

    List<Map<String, Object>> rows = query("SELECT * FROM identity.outbox_message ORDER BY id");
    assertThat(rows)
        .extracting(row -> row.get("type") + ":" + row.get("status"))
        .containsExactlyInAnyOrder(
            "InvitationClaimRequested:DELIVERED",
            "InvitationClaimRequested:DELIVERED",
            "UserRegistered:HELD",
            "UserProfileUpdated:HELD");
    assertThat(rows)
        .allSatisfy(row ->
            assertThat(row.toString())
                .doesNotContainIgnoringCase(NAME)
                .doesNotContainIgnoringCase(NEW_NAME)
                .doesNotContainIgnoringCase(EMAIL));
  }

  @Test
  @DisplayName(
      "SC-IDENT-037 — claim livré du premier coup : e-mail envoyé puis effacé ; le rattrapage en attente garde le sien")
  void erasedWhenDeliveredAtOnce() throws Exception {
    boardAnswers(200);
    registeredToken(NAME, EMAIL, PASSWORD);

    assertThat(sentEmails()).containsExactly(EMAIL);
    List<Map<String, Object>> claims = claims();
    assertThat(claims).extracting(c -> c.get("status")).containsExactly("DELIVERED", "PENDING");
    assertErased(claims.getFirst());
    assertThat(payload(claims.get(1)).path("email").asString()).isEqualTo(EMAIL);
  }

  @Test
  @DisplayName(
      "SC-IDENT-037 — claim livré par le relais après un échec : e-mail gardé pour le rejeu, puis effacé")
  void erasedWhenDeliveredByRelay() throws Exception {
    boardAnswers(500);
    registeredToken(NAME, EMAIL, PASSWORD);
    assertThat(claims().getFirst().get("status")).isEqualTo("PENDING");
    assertThat(payload(claims().getFirst()).path("email").asString()).isEqualTo(EMAIL);

    BOARD.resetAll();
    boardAnswers(200);
    CLOCK.advance(Duration.ofSeconds(5));
    relay.deliverDue(20);

    assertThat(sentEmails()).containsExactly(EMAIL);
    assertThat(claims().getFirst().get("status")).isEqualTo("DELIVERED");
    assertErased(claims().getFirst());
  }

  @Test
  @DisplayName(
      "SC-IDENT-037 — claim FAILED : e-mail gardé ; remis en PENDING à la main, il est livré puis effacé")
  void failedKeepsEmailForManualReplay() throws Exception {
    boardAnswers(401);
    registeredToken(NAME, EMAIL, PASSWORD);
    assertThat(claims().getFirst().get("status")).isEqualTo("FAILED");
    assertThat(payload(claims().getFirst()).path("email").asString()).isEqualTo(EMAIL);

    BOARD.resetAll();
    boardAnswers(200);
    MariaDbContainerSupport.rootExecute(
        List.of("UPDATE identity.outbox_message SET status = 'PENDING' WHERE status = 'FAILED'"));
    relay.deliverDue(20);

    assertThat(sentEmails()).containsExactly(EMAIL);
    assertThat(claims().getFirst().get("status")).isEqualTo("DELIVERED");
    assertErased(claims().getFirst());
  }

  @Test
  @DisplayName(
      "SC-IDENT-037 — passage à DELIVERED et effacement de l'e-mail dans la même écriture (déclencheur MariaDB)")
  void erasedInTheSameWrite() throws Exception {
    // Refuse toute écriture où « livré » et « e-mail effacé » ne vont pas ensemble.
    MariaDbContainerSupport.rootExecute(
        List.of(
            """
            CREATE TRIGGER identity.sc_ident_037 BEFORE UPDATE ON identity.outbox_message
            FOR EACH ROW
            IF NEW.type = 'InvitationClaimRequested'
               AND (NEW.status = 'DELIVERED') = JSON_EXISTS(NEW.payload, '$.email') THEN
              SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'livraison et effacement en deux ecritures';
            END IF
            """));
    try {
      boardAnswers(200);
      registeredToken(NAME, EMAIL, PASSWORD);
      assertThat(sentEmails()).containsExactly(EMAIL);
      assertThat(claims().getFirst().get("status")).isEqualTo("DELIVERED");
    } finally {
      MariaDbContainerSupport.rootExecute(List.of("DROP TRIGGER identity.sc_ident_037"));
    }
  }

  private static void boardAnswers(int status) {
    BOARD.stubFor(
        post(urlEqualTo(PATH))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        status == 200 ? "{\"claimed\":0,\"boardIds\":[]}" : "{\"error\":\"x\"}")));
  }

  private static List<String> sentEmails() {
    return BOARD.findAll(postRequestedFor(urlEqualTo(PATH))).stream()
        .map(call -> JSON.readTree(call.getBodyAsString()).path("email").asString())
        .toList();
  }

  private static List<Map<String, Object>> claims() {
    return query(
        "SELECT * FROM identity.outbox_message WHERE type = 'InvitationClaimRequested' ORDER BY id");
  }

  private static JsonNode payload(Map<String, Object> row) {
    return JSON.readTree((String) row.get("payload"));
  }

  /** L'e-mail est parti ; les identifiants restent. */
  private static void assertErased(Map<String, Object> claim) {
    JsonNode payload = payload(claim);
    assertThat(new ArrayList<>(payload.propertyNames()))
        .containsExactlyInAnyOrder("eventId", "userId");
    assertThat(payload.get("eventId").asString()).isEqualTo(claim.get("event_id"));
    assertThat(payload.get("userId").asInt())
        .isEqualTo(((Number) claim.get("aggregate_id")).intValue());
  }
}
