package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.taskora.notification.application.port.out.PushWakeUpPort;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.PushT2TestConfig;
import com.taskora.notification.support.T3TestBase;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * SC-NOTIF-002 et SC-NOTIF-026 — {@code POST /internal/notifications} : réponses, lignes et charges
 * push identiques à Symfony. Le réveil est simulé : les lignes de la file restent telles
 * qu'écrites.
 */
class CreateNotificationsIT extends T3TestBase {
  @MockitoBean PushWakeUpPort wakeUp;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  @BeforeEach
  void freeze() {
    PushT2TestConfig.freezeAt(NOW);
  }

  @AfterEach
  void dropTrigger() {
    NotifData.exec("DROP TRIGGER IF EXISTS notification.t3_boom");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-002 acteur exclu, doublons retirés, destinataire inconnu ignoré, ordre de Notifier ;"
          + " lignes et reçu exacts")
  void createsLikeNotifier() {
    Map<String, Object> body = requested(CARLA, BOB, ALICE, CARLA, 999_999);
    String eventId = (String) body.get("eventId");
    body.put("eventId", eventId.toUpperCase(Locale.ROOT));

    assertCreated(create(json(body)), 2);

    List<Map<String, Object>> rows = notifications();
    assertThat(rows).extracting(r -> r.get("recipient_id")).containsExactly(CARLA, BOB);
    assertThat(rows)
        .allSatisfy(r -> {
          assertThat(r.get("actor_id")).isEqualTo(ALICE);
          assertThat(r.get("type")).isEqualTo("card_comment");
          assertThat(r.get("message")).isEqualTo("Salut /é");
          assertThat(r.get("board_id")).isEqualTo(NotifData.BOARD);
          assertThat(r.get("card_id")).isEqualTo(NotifData.CARD);
          assertThat(String.valueOf(r.get("is_read"))).isIn("0", "false");
          assertThat(r.get("created_at")).isEqualTo("2026-12-20 11:15:30");
        });
    assertThat(receipts())
        .containsExactly(
            Map.of(
                "event_id", eventId,
                "type", "NotificationRequested",
                "received_at", "2026-12-20 11:15:30"));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-028 file : une ligne PENDING par destinataire retenu, octets exacts, échéance à 24 h")
  void queuesOneRowPerRecipient() {
    assertCreated(create(json(requested(CARLA, BOB))), 2);

    List<Map<String, Object>> rows = deliveries();
    assertThat(rows).extracting(r -> r.get("user_id")).containsExactly(CARLA, BOB);
    assertThat(rows)
        .allSatisfy(r -> {
          assertThat(r.get("payload"))
              .isEqualTo(
                  "{\"title\":\"Tableau Alpha\",\"body\":\"Salut /é\",\"url\":\"/boards/9601?card=9601\","
                      + "\"tag\":\"card-9601\",\"type\":\"card_comment\"}");
          assertThat(r.get("status")).isEqualTo("PENDING");
          assertThat(((Number) r.get("attempts")).intValue()).isZero();
          assertThat(r.get("subscription_id")).isNull();
          assertThat(utc(r.get("created_at"))).isEqualTo(NOW);
          assertThat(utc(r.get("available_at"))).isBeforeOrEqualTo(NOW);
          assertThat(utc(r.get("expires_at"))).isEqualTo(NOW.plusSeconds(86_400));
        });
    assertThat(rows).extracting(r -> r.get("delivery_id")).doesNotHaveDuplicates();
  }

  @ParameterizedTest(name = "boardId={0} cardId={1}")
  @CsvSource(
      delimiter = '|',
      nullValues = "null",
      value = {
        "9601 | null | {\"title\":\"Tableau Alpha\",\"body\":\"m\",\"url\":\"/boards/9601\",\"tag\":\"board_invite\",\"type\":\"board_invite\"}",
        "null | null | {\"title\":\"Taskora\",\"body\":\"m\",\"url\":\"/boards\",\"tag\":\"board_invite\",\"type\":\"board_invite\"}"
      })
  @DisplayName("SC-PUSH-006 titre, URL et étiquette selon le tableau et la carte, actorId nul")
  void payloadVariants(Integer board, Integer card, String expected) {
    Map<String, Object> body = requested(BOB);
    body.put("type", "board_invite");
    body.put("message", "m");
    body.put("actorId", null);
    body.put("boardId", board);
    body.put("cardId", card);

    assertCreated(create(json(body)), 1);

    assertThat(notifications().getFirst().get("actor_id")).isNull();
    assertThat(deliveries()).extracting(r -> r.get("payload")).containsExactly(expected);
  }

  @ParameterizedTest(name = "{0}={1}")
  @CsvSource({
    "boardId,999999",
    "cardId,999999",
    "boardId,2147483648",
    "cardId,2147483648",
    "boardId,9223372036854775807"
  })
  @DisplayName(
      "SC-NOTIF-026 tableau ou carte disparu, ou hors INT : 200 {created:0}, reçu conservé, rien"
          + " d'autre")
  void vanishedParent(String field, long value) {
    Map<String, Object> body = requested(BOB);
    body.put(field, value);

    assertCreated(create(json(body)), 0);

    assertThat(notifications()).isEmpty();
    assertThat(deliveries()).isEmpty();
    assertThat(receipts()).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-026 acteur inconnu → actor_id nul ; destinataire hors INT ignoré ; acteur seul"
          + " destinataire → {created:0}")
  void unknownActorAndSelfOnly() {
    Map<String, Object> body = requested(3_000_000_000L, BOB);
    body.put("actorId", 999_999);
    assertCreated(create(json(body)), 1);
    assertThat(notifications()).extracting(r -> r.get("actor_id")).containsExactly((Object) null);

    assertCreated(create(json(requested(ALICE, ALICE))), 0);
    assertThat(notifications()).hasSize(1);
    assertThat(receipts()).hasSize(2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-026 500 destinataires : 500 notifications dans l'ordre et 500 lignes de file")
  void fiveHundredRecipients() {
    List<Object> ids = new ArrayList<>();
    List<String> users = new ArrayList<>();
    for (int id = 9700; id < 10_200; id++) {
      ids.add(id);
      users.add(
          "("
              + id
              + ", '"
              + NotifData.email(id)
              + "', 'U', 'hash-factice', '#6366f1', '[]', '"
              + NotifData.STAMP
              + "')");
    }
    NotifData.exec(
        "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
            + " VALUES "
            + String.join(",", users));

    assertCreated(create(json(requested(ids.toArray()))), 500);

    assertThat(notifications())
        .extracting(r -> r.get("recipient_id"))
        .containsExactlyElementsOf(ids);
    assertThat(deliveries()).hasSize(500);
  }

  @Test
  @DisplayName("SC-NOTIF-027 même eventId rejoué : {created:0}, aucune ligne de plus")
  void replay() {
    String body = json(requested(BOB));
    assertCreated(create(body), 1);
    assertCreated(create(body), 0);
    assertThat(notifications()).hasSize(1);
    assertThat(deliveries()).hasSize(1);
  }

  @Test
  @DisplayName("SC-NOTIF-028 le relais n'est réveillé qu'après la validation de la transaction")
  void wakeUpAfterCommit() {
    AtomicLong visible = new AtomicLong(-1);
    doAnswer(
            invocation -> {
              // Autre connexion : ne voit que les données validées.
              visible.set(
                  NotificationDatabase.count("SELECT COUNT(*) FROM notification.push_delivery"));
              return null;
            })
        .when(wakeUp)
        .wakeUp();

    assertCreated(create(json(requested(BOB, CARLA))), 2);

    verify(wakeUp, atLeastOnce()).wakeUp();
    assertThat(visible).hasValue(2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-027 échec de la file : 500 sans détail, ni reçu ni notification, le rejeu crée")
  void rollbackIsTotal() {
    NotifData.exec(
        "CREATE TRIGGER notification.t3_boom BEFORE INSERT ON notification.push_delivery"
            + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne de test'");
    String body = json(requested(BOB));

    Response failed = create(body);

    assertThat(failed.statusCode()).as(failed.asString()).isEqualTo(500);
    assertThat(failed.asString()).isEqualTo("{\"error\":\"Erreur interne du serveur.\"}");
    assertThat(notifications()).isEmpty();
    assertThat(receipts()).isEmpty();
    verify(wakeUp, never()).wakeUp();

    NotifData.exec("DROP TRIGGER notification.t3_boom");
    assertCreated(create(body), 1);
  }
}
