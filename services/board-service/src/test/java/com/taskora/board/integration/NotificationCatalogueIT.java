package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.OpenApiContracts;
import com.taskora.board.support.SymfonyStub;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-003 — catalogue des déclencheurs (notifications-push.md, tableau § 1) : un cas par type,
 * chacun déclenché par l'action réelle de board-service ({@code board_invite} en a deux). Chaque
 * cas compare l'ensemble complet des notifications produites par l'action (type, destinataires,
 * message, auteur, {@code boardId}, {@code cardId}) au corps livré à {@code POST
 * /internal/notifications}.
 *
 * <p>Le message {@code card_comment} est coupé par {@code mb_strimwidth(…, 0, 80, '…')}
 * (phase-3-board-service.md) : la largeur 80 comprend les points de suspension. Le délai de 2 s de
 * bout en bout n'est pas mesuré ici (e2e).
 */
class NotificationCatalogueIT extends T4ApiTestBase {
  private static final int CARD = T2Fixture.F_FIELD_VALUE; // « Note de frais » : Carla et Marc

  /** Notification attendue ou reçue ; destinataires triés, doublons conservés. */
  private record Note(
      String type,
      List<Integer> recipients,
      String message,
      Integer actorId,
      Integer boardId,
      Integer cardId) {
    Note {
      recipients = recipients.stream().sorted().toList();
    }
  }

  private static Integer intOrNull(JsonNode body, String field) {
    JsonNode value = body.get(field);
    return value == null || value.isNull() ? null : value.asInt();
  }

  /**
   * Toutes les notifications de l'action. L'outbox, écrite dans la transaction métier, donne leur
   * nombre dès la réponse HTTP ; on attend ensuite leur livraison et on lit les corps reçus.
   */
  private List<Note> notifications() {
    List<JsonNode> stored = outboxPayloads("symfony-notifications");
    await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> SymfonyStub.notifications().size() >= stored.size());
    List<LoggedRequest> calls = SymfonyStub.notifications();
    for (LoggedRequest call : calls) {
      OpenApiContracts.assertNotificationRequestConforms(
          call.getBodyAsString(), BOARD_TO_SYMFONY_SECRET);
    }
    List<JsonNode> delivered = notificationBodies();
    assertThat(delivered).containsExactlyInAnyOrderElementsOf(stored);
    return delivered.stream()
        .map(n -> {
          assertThat(UUID.fromString(n.get("eventId").asString())).isNotNull();
          return new Note(
              n.get("type").asString(),
              ints(n.get("recipientIds")),
              n.get("message").asString(),
              intOrNull(n, "actorId"),
              intOrNull(n, "boardId"),
              intOrNull(n, "cardId"));
        })
        .toList();
  }

  private List<Note> notificationsOf(String type) {
    return notifications().stream().filter(n -> type.equals(n.type())).toList();
  }

  private void addDora(String token) {
    assertStatus(
        post(token, "/api/boards/101/members", "{\"email\":\"" + Fixture.DORA_EMAIL + "\"}"), 201);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 board_invite — ajout d'un membre existant : au nouveau membre seul, sans carte")
  void boardInviteOnMemberAdded() {
    addDora(alice());

    assertThat(notificationsOf("board_invite"))
        .containsExactly(
            new Note(
                "board_invite",
                List.of(Fixture.DORA),
                "Alice Martin vous a ajouté au tableau « Lancement produit »",
                Fixture.ALICE,
                Fixture.IMPORTED,
                null));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 board_invite — inscription d'un invité : une par tableau rejoint, au nouveau membre seul")
  void boardInviteOnInvitationClaimed() {
    assertStatus(
        claim(
            IDENTITY_TO_BOARD_SECRET,
            "{\"eventId\":\""
                + UUID.randomUUID()
                + "\",\"userId\":"
                + Fixture.INES
                + ",\"email\":\""
                + Fixture.INES_EMAIL
                + "\"}"),
        200);

    assertThat(notifications())
        .containsExactlyInAnyOrder(
            new Note(
                "board_invite",
                List.of(Fixture.INES),
                "Alice Martin vous a ajouté au tableau « Lancement produit »",
                Fixture.ALICE,
                Fixture.LAUNCH,
                null),
            new Note(
                "board_invite",
                List.of(Fixture.INES),
                "Alice Martin vous a ajouté au tableau « Essai faux »",
                Fixture.ALICE,
                Fixture.OLD_TRASHED,
                null));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 member_joined — ajout par un admin : aux autres membres, ni l'auteur ni le nouveau membre")
  void memberJoined() {
    addDora(bruno());

    assertThat(notificationsOf("member_joined"))
        .containsExactly(
            new Note(
                "member_joined",
                List.of(Fixture.BRUNO, Fixture.CARLA, Fixture.MARC),
                "Dora Libre a rejoint le tableau « Lancement produit »",
                Fixture.BRUNO,
                Fixture.LAUNCH,
                null));
    assertThat(notifications()).as("member_joined et board_invite seulement").hasSize(2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 member_removed — retrait par un admin : au membre retiré seul, sans tableau lié")
  void memberRemoved() {
    assertStatus(delete(bruno(), "/api/boards/101/members/" + Fixture.CARLA), 204);

    assertThat(notifications())
        .containsExactly(
            new Note(
                "member_removed",
                List.of(Fixture.CARLA),
                "Bruno Admin vous a retiré du tableau « Lancement produit »",
                Fixture.BRUNO,
                Fixture.LAUNCH,
                null));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 card_assigned — assignation : à l'assigné seul ; s'assigner soi-même ne notifie pas")
  void cardAssigned() {
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.ADMIN), 200);
    assertStatus(t2.toggleAssignee(owner(), CARD, T2Fixture.OWNER), 200);

    assertThat(notifications())
        .containsExactly(
            new Note(
                "card_moved",
                List.of(T2Fixture.ADMIN),
                "Alice Martin vous a assigné la carte « Note de frais »",
                T2Fixture.OWNER,
                T2Fixture.BOARD,
                CARD));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 card_moved — changement de liste par un assigné : aux autres assignés, pas à lui")
  void cardMoved() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card_assignee (card_id, user_id) VALUES (?, ?)",
        CARD,
        T2Fixture.ADMIN);

    assertStatus(t2.moveCard(member(), CARD, T2Fixture.LIST_EMPTY, 0), 200);

    assertThat(notifications())
        .containsExactly(
            new Note(
                "card_moved",
                List.of(T2Fixture.ADMIN, T2Fixture.MEMBER_2),
                "Carla Membre a déplacé « Note de frais » vers « Terminé »",
                T2Fixture.MEMBER,
                T2Fixture.BOARD,
                CARD + 1));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 card_due — échéance fixée par un assigné : aux autres assignés ; la retirer ne notifie pas")
  void cardDue() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card_assignee (card_id, user_id) VALUES (?, ?)",
        CARD,
        T2Fixture.ADMIN);

    assertStatus(t2.updateCard(member(), CARD, "{\"dueDate\":\"2026-12-02T09:00:00Z\"}"), 200);
    assertStatus(t2.updateCard(member(), CARD, "{\"dueDate\":null}"), 200);

    assertThat(notifications())
        .containsExactly(
            new Note(
                "card_due",
                List.of(T2Fixture.ADMIN, T2Fixture.MEMBER_2),
                "Carla Membre a fixé l'échéance de « Note de frais » au 03/12/2026",
                T2Fixture.MEMBER,
                T2Fixture.BOARD,
                CARD));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-003 card_comment — commentaire avec mentions : assignés, créateur et mentionnés, sans l'auteur ni doublon, texte coupé à la largeur 80")
  void cardComment() {
    String chips =
        "<span data-type=\"mention\" data-id=\""
            + T4Fixture.DAN
            + "\">@Dan</span><span data-type=\"mention\" data-id=\""
            + Fixture.MARC
            + "\">@Marc</span>";

    assertStatus(
        t4.comment(carla(), T4Fixture.CARD, "<p>" + "a".repeat(100) + " " + chips + "</p>"), 201);

    assertThat(notifications())
        .containsExactly(
            new Note(
                "card_comment",
                List.of(Fixture.BRUNO, Fixture.MARC, T4Fixture.DAN),
                "Carla Membre a commenté « "
                    + T4Fixture.CARD_TITLE
                    + " » : "
                    + "a".repeat(80)
                    + "…",
                Fixture.CARLA,
                T4Fixture.BOARD,
                T4Fixture.CARD));
  }
}
