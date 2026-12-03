package com.taskora.board.integration;

import static com.taskora.board.support.T2Requests.body;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.OpenApiContracts;
import com.taskora.board.support.SymfonyStub;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-038 — notifications des cartes via l'outbox : {@code card_assigned}, {@code card_moved},
 * {@code card_due}, composées par board-service (textes exacts de cards.md), écrites dans la
 * transaction métier, livrées à {@code POST /internal/notifications} (WireMock) après validation.
 * Jamais l'acteur ; déplacement dans la même liste et même échéance (E32) : rien ; requête refusée
 * : rien ; Symfony indisponible : livraison différée sans bloquer la requête.
 *
 * <p>Carte 3014 « Note de frais » : assignée à Carla (3) et Marc (4) ; « Dan » est Bruno (2).
 */
class CardNotificationOutboxIT extends T2ApiTestBase {
  private static final int CARD = T2Fixture.F_FIELD_VALUE; // 3014
  private static final int ALICE = 1;
  private static final int BRUNO = 2;
  private static final int CARLA = 3;
  private static final int MARC = 4;

  private DeliverPendingMessagesUseCase relay() {
    return bean(DeliverPendingMessagesUseCase.class);
  }

  /**
   * Attend {@code expected} livraisons et rend les corps, contrôlés contre le contrat et le secret.
   */
  private List<JsonNode> awaitNotifications(int expected) {
    await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> SymfonyStub.notifications().size() >= expected);
    List<LoggedRequest> calls = SymfonyStub.notifications();
    assertThat(calls).as("nombre de livraisons").hasSize(expected);
    for (LoggedRequest c : calls) {
      OpenApiContracts.assertNotificationRequestConforms(
          c.getBodyAsString(), BOARD_TO_SYMFONY_SECRET);
      assertThat(c.getHeader("X-Internal-Secret")).isEqualTo(BOARD_TO_SYMFONY_SECRET);
    }
    return notificationBodies();
  }

  private static JsonNode one(List<JsonNode> all, String type) {
    List<JsonNode> found = all.stream().filter(n -> type.equals(n.get("type").asString())).toList();
    assertThat(found).as("une notification %s", type).hasSize(1);
    return found.getFirst();
  }

  private static void assertNoMessageAtAll() {
    assertThat(T2Sql.outboxCount()).as("aucun message d'outbox").isZero();
  }

  private void assertNothingWasSent() {
    assertNoMessageAtAll();
    assertThat(relay().deliverDue(50)).as("rien à livrer").isZero();
    assertThat(SymfonyStub.notifications()).as("aucun appel à Symfony").isEmpty();
  }

  private void assignBrunoToTheCard() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card_assignee (card_id, user_id) VALUES (?, ?)", CARD, BRUNO);
  }

  // ------------------------------------------------------------------ destinataires et textes
  // exacts

  @Test
  @DisplayName(
      "SC-CARD-038 — Alice assigne Dan, déplace la carte, fixe l'échéance : Dan reçoit card_assigned ; Bob, Carla et Dan card_moved puis card_due ; textes exacts, jamais Alice")
  void assignMoveDue() {
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.ADMIN), 200);
    assertStatus(t2.moveCard(owner(), CARD, T2Fixture.LIST_EMPTY, 0), 200);
    assertStatus(t2.updateCard(owner(), CARD, "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}"), 200);
    List<JsonNode> all = awaitNotifications(3);

    JsonNode assigned = one(all, "card_assigned");
    assertThat(recipientsOf(assigned)).containsExactly(BRUNO);
    assertThat(assigned.get("message").asString())
        .isEqualTo("Alice Martin vous a assigné la carte « Note de frais »");

    JsonNode moved = one(all, "card_moved");
    assertThat(recipientsOf(moved)).containsExactlyInAnyOrder(BRUNO, CARLA, MARC);
    assertThat(moved.get("message").asString())
        .isEqualTo("Alice Martin a déplacé « Note de frais » vers « Terminé »");

    JsonNode due = one(all, "card_due");
    assertThat(recipientsOf(due)).containsExactlyInAnyOrder(BRUNO, CARLA, MARC);
    assertThat(due.get("message").asString())
        .isEqualTo("Alice Martin a fixé l'échéance de « Note de frais » au 01/12/2026");

    for (JsonNode n : all) {
      assertThat(n.get("actorId").asInt()).isEqualTo(ALICE);
      assertThat(recipientsOf(n)).as("jamais l'acteur").doesNotContain(ALICE);
      assertThat(n.get("boardId").asInt()).isEqualTo(T2Fixture.BOARD);
      assertThat(n.get("cardId").asInt()).isEqualTo(CARD);
      assertThat(UUID.fromString(n.get("eventId").asString())).isNotNull();
    }
    assertThat(
            all.stream()
                .map(n -> n.get("eventId").asString())
                .collect(java.util.stream.Collectors.toSet()))
        .as("un eventId par message")
        .hasSize(3);
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — le message d'outbox est exactement le corps envoyé à Symfony : destination symfony-notifications, tableau en aggregate_id, livré une fois")
  void outboxRowIsTheDeliveredBody() {
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.ADMIN), 200);
    List<JsonNode> sent = awaitNotifications(1);
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(outbox("symfony-notifications"))
                .singleElement()
                .satisfies(m -> {
                  assertThat(m.get("status")).isEqualTo("DELIVERED");
                  assertThat(((Number) m.get("aggregate_id")).intValue())
                      .isEqualTo(T2Fixture.BOARD);
                  assertThat(m.get("type")).isEqualTo("NotificationRequested");
                  assertThat(m.get("event_id"))
                      .isEqualTo(sent.getFirst().get("eventId").asString());
                }));
    assertThat(T2Sql.outboxPayloadsFor("symfony-notifications")).containsExactly(sent.getFirst());
    assertThat(outbox("broker"))
        .as("aucun événement de domaine nouveau en T2 pour l'assignation")
        .isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — l'acteur assigné à la carte ne reçoit rien : Carla déplace la carte et fixe l'échéance, destinataires = les autres assignés")
  void actorIsNeverARecipient() {
    assignBrunoToTheCard();
    assertStatus(t2.moveCard(member(), CARD, T2Fixture.LIST_EMPTY, 0), 200);
    assertStatus(t2.updateCard(member(), CARD, "{\"dueDate\":\"2026-12-02T09:00:00Z\"}"), 200);
    assertStatus(t2.toggleAssignee(member(), CARD, T2Fixture.OWNER), 200);
    List<JsonNode> all = awaitNotifications(3);
    JsonNode moved = one(all, "card_moved");
    assertThat(recipientsOf(moved)).containsExactlyInAnyOrder(BRUNO, MARC);
    assertThat(moved.get("message").asString())
        .isEqualTo("Carla Membre a déplacé « Note de frais » vers « Terminé »");
    JsonNode due = one(all, "card_due");
    assertThat(recipientsOf(due)).containsExactlyInAnyOrder(BRUNO, MARC);
    assertThat(due.get("message").asString())
        .isEqualTo("Carla Membre a fixé l'échéance de « Note de frais » au 02/12/2026");
    JsonNode assigned = one(all, "card_assigned");
    assertThat(recipientsOf(assigned)).containsExactly(ALICE);
    assertThat(assigned.get("message").asString())
        .isEqualTo("Carla Membre vous a assigné la carte « Note de frais »");
    all.forEach(n -> assertThat(n.get("actorId").asInt()).isEqualTo(CARLA));
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — seul assigné = l'acteur, ou aucun assigné : aucune notification (pas de message vide dans l'outbox)")
  void noRecipientNoMessage() {
    // 3013 est assignée à Marc seulement ; 3003 n'a aucun assigné
    assertStatus(t2.moveCard(member2(), T2Fixture.F_ASSIGNEE_MARC, T2Fixture.LIST_EMPTY, 0), 200);
    assertStatus(
        t2.updateCard(
            member2(), T2Fixture.F_ASSIGNEE_MARC, "{\"dueDate\":\"2026-12-01T16:00:00Z\"}"),
        200);
    assertStatus(t2.moveCard(owner(), T2Fixture.CARD_C, T2Fixture.LIST_EMPTY, 0), 200);
    assertStatus(
        t2.updateCard(owner(), T2Fixture.CARD_C, "{\"dueDate\":\"2026-12-01T16:00:00Z\"}"), 200);
    assertNothingWasSent();
  }

  @Test
  @DisplayName("SC-CARD-038 — désassigner ne notifie personne ; s'assigner soi-même non plus")
  void unassignAndSelfAssignAreSilent() {
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.MEMBER), 200); // Carla retirée
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.OWNER), 200); // Alice s'assigne
    assertNothingWasSent();
  }

  // ------------------------------------------------------------------ cas où rien ne part

  @Test
  @DisplayName(
      "SC-CARD-038 — déplacement dans la même liste (autre position ou même position) : ni activité « moved » ni notification")
  void moveWithinTheSameListNotifiesNobody() {
    long before = LotBCards.lastActivityId();
    assertStatus(t2.moveCard(owner(), T2Fixture.F_ASSIGNEE_MARC, T2Fixture.LIST_FILTERS, 0), 200);
    assertStatus(t2.moveCard(owner(), T2Fixture.F_ASSIGNEE_MARC, T2Fixture.LIST_FILTERS, 10), 200);
    assertStatus(t2.moveCard(owner(), CARD, T2Fixture.LIST_FILTERS, 4), 200);
    assertThat(LotBCards.activitiesSince(before, T2Fixture.F_ASSIGNEE_MARC)).isEmpty();
    assertNothingWasSent();
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — même échéance renvoyée (E32) ou échéance retirée : aucune nouvelle notification ; un autre instant : nouvelle notification")
  void dueNotificationOnlyWhenTheInstantChanges() {
    assertStatus(t2.updateCard(owner(), CARD, "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}"), 200);
    awaitNotifications(1);
    long rows = T2Sql.outboxCount();
    assertStatus(t2.updateCard(owner(), CARD, "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}"), 200);
    assertStatus(t2.updateCard(owner(), CARD, "{\"dueDate\":\"2026-12-01T17:00:00+01:00\"}"), 200);
    assertThat(T2Sql.outboxCount()).as("même instant, E32").isEqualTo(rows);
    assertStatus(t2.updateCard(owner(), CARD, "{\"dueDate\":null}"), 200);
    assertThat(T2Sql.outboxCount()).as("retrait : rien").isEqualTo(rows);
    assertStatus(t2.updateCard(owner(), CARD, "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}"), 200);
    assertThat(T2Sql.outboxCount())
        .as("rétablie après un retrait : l'instant a changé")
        .isEqualTo(rows + 1);
    assertStatus(
        t2.updateCard(owner(), CARD, "{\"title\":\"Autre titre\",\"priority\":\"high\"}"), 200);
    assertThat(T2Sql.outboxCount()).as("autres champs : rien").isEqualTo(rows + 1);
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — requête en erreur (400, 404) : aucun message d'outbox, aucun appel à Symfony")
  void failedRequestsSendNothing() {
    assertNoWrites(() -> {
      assertError(
          t2.updateCard(owner(), CARD, "{\"title\":\"Nouveau\",\"dueDate\":\"pas-une-date\"}"),
          400,
          "Date invalide.");
      assertError(
          t2.updateCard(owner(), CARD, "{\"title\":\"\",\"dueDate\":\"2026-12-01\"}"),
          400,
          "Le champ \"title\" est obligatoire.");
      assertError(
          t2.toggleAssignee(owner(), CARD, T2Fixture.NON_MEMBER),
          400,
          "Cet utilisateur n'est pas membre du tableau.");
      assertError(
          t2.moveCard(owner(), CARD, T2Fixture.LIST_ARCHIVED, 0),
          400,
          "Impossible de déplacer une carte vers une liste archivée.");
      assertError(
          t2.moveCard(owner(), CARD, T2Fixture.LIST_B_OPEN, 0), 404, "Ressource introuvable.");
      assertError(
          t2.toggleAssignee(nonMember(), CARD, T2Fixture.OWNER), 404, "Ressource introuvable.");
      assertError(
          t2.updateCard(nonMember(), CARD, "{\"dueDate\":\"2026-12-01\"}"),
          404,
          "Ressource introuvable.");
    });
    assertNothingWasSent();
  }

  // ------------------------------------------------------------------ textes exacts, cas limites

  @Test
  @DisplayName(
      "SC-CARD-038 — texte exact avec guillemets, HTML et emoji dans le titre : aucun échappement ni altération")
  void messageKeepsTheTitleVerbatim() {
    String title = "Tâche « spéciale » <b>&amp;</b> \"q\" 😀 / \\";
    assertStatus(t2.updateCard(owner(), CARD, body("title", title)), 200);
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.ADMIN), 200);
    JsonNode assigned = one(awaitNotifications(1), "card_assigned");
    assertThat(assigned.get("message").asString())
        .isEqualTo("Alice Martin vous a assigné la carte « " + title + " »");
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — échéance et titre dans la même requête : le message cite le nouveau titre ; la date est celle de l'instant en UTC (JJ/MM/AAAA, zéros)")
  void dueMessageUsesTheNewTitleAndTheUtcDate() {
    assertStatus(
        t2.updateCard(
            owner(), CARD, "{\"title\":\"Titre neuf\",\"dueDate\":\"2026-12-01T23:30:00-02:00\"}"),
        200);
    JsonNode due = one(awaitNotifications(1), "card_due");
    assertThat(due.get("message").asString())
        .isEqualTo("Alice Martin a fixé l'échéance de « Titre neuf » au 02/12/2026");
    assertThat(due.get("message").asString().length()).isLessThanOrEqualTo(500);
    SymfonyStub.reset();
    assertStatus(t2.updateCard(owner(), CARD, "{\"dueDate\":\"2027-01-05T08:00:00Z\"}"), 200);
    JsonNode second = one(awaitNotifications(1), "card_due");
    assertThat(second.get("message").asString())
        .isEqualTo("Alice Martin a fixé l'échéance de « Titre neuf » au 05/01/2027");
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — l'acteur est celui du jeton (Bruno, jeton identity) : nom dans le texte et actorId")
  void actorComesFromTheToken() {
    assertStatus(t2.moveCard(admin(), CARD, T2Fixture.LIST_EMPTY, 0), 200);
    JsonNode moved = one(awaitNotifications(1), "card_moved");
    assertThat(moved.get("actorId").asInt()).isEqualTo(BRUNO);
    assertThat(moved.get("message").asString())
        .isEqualTo("Bruno Admin a déplacé « Note de frais » vers « Terminé »");
    assertThat(recipientsOf(moved)).containsExactlyInAnyOrder(CARLA, MARC);
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — titre de la liste de destination cité tel quel (accents, apostrophes)")
  void moveMessageQuotesTheTargetListTitle() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.board_list SET title = 'À valider d''urgence « P1 »' WHERE id = ?",
        T2Fixture.LIST_EMPTY);
    assertStatus(t2.moveCard(owner(), CARD, T2Fixture.LIST_EMPTY, 0), 200);
    JsonNode moved = one(awaitNotifications(1), "card_moved");
    assertThat(moved.get("message").asString())
        .isEqualTo("Alice Martin a déplacé « Note de frais » vers « À valider d'urgence « P1 » »");
  }

  // ------------------------------------------------------------------ Symfony indisponible

  @Test
  @DisplayName(
      "SC-CARD-038 — Symfony indisponible (503) : la requête réussit quand même, le message reste PENDING puis est livré une fois après rétablissement")
  void deferredDeliveryWhenSymfonyIsDown() {
    SymfonyStub.server().resetMappings();
    SymfonyStub.answer(503);
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.ADMIN), 200);
    assertThat(LotBCards.assigneeIds(CARD)).as("la modification est validée").contains(BRUNO);
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(outbox("symfony-notifications"))
                .singleElement()
                .satisfies(m -> {
                  assertThat(m.get("status")).isEqualTo("PENDING");
                  assertThat(((Number) m.get("attempts")).intValue()).isEqualTo(1);
                }));
    SymfonyStub.reset();
    CLOCK.advance(Duration.ofMinutes(10));
    relay().deliverDue(50);
    assertThat(outbox("symfony-notifications"))
        .singleElement()
        .satisfies(m -> assertThat(m.get("status")).isEqualTo("DELIVERED"));
    List<JsonNode> sent = awaitNotifications(1);
    assertThat(sent.getFirst().get("eventId").asString())
        .isEqualTo(outbox("symfony-notifications").getFirst().get("event_id"));
    relay().deliverDue(50);
    assertThat(SymfonyStub.notifications()).as("livrée une seule fois").hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — Symfony très lent (4,5 s) : la requête de l'utilisateur ne l'attend pas, le message est rejouable")
  void slowSymfonyDoesNotSlowTheRequest() {
    SymfonyStub.server().resetMappings();
    SymfonyStub.answerAfter(200, 4_500);
    long started = System.nanoTime();
    Response r = t2.toggleAssignee(owner(), CARD, T2Fixture.ADMIN);
    long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    assertStatus(r, 200);
    assertThat(elapsedMillis).as("l'API ne dépend pas de la vitesse de Symfony").isLessThan(2_500);
    assertThat(outbox("symfony-notifications")).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-038 — un seul message par action, tous destinataires réunis (pas un message par destinataire)")
  void oneMessagePerAction() {
    assignBrunoToTheCard();
    assertStatus(t2.moveCard(owner(), CARD, T2Fixture.LIST_EMPTY, 0), 200);
    awaitNotifications(1);
    Set<Integer> recipients = new HashSet<>(recipientsOf(notificationBodies().getFirst()));
    assertThat(recipients).containsExactlyInAnyOrder(BRUNO, CARLA, MARC);
    assertThat(outbox("symfony-notifications")).hasSize(1);
    List<Map<String, Object>> rows = outbox("symfony-notifications");
    assertThat(rows.getFirst().get("destination")).isEqualTo("symfony-notifications");
  }
}
