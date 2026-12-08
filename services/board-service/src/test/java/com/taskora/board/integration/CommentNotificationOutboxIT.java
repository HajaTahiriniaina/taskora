package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.OpenApiContracts;
import com.taskora.board.support.SymfonyStub;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import com.taskora.board.support.T4Oracle;
import com.taskora.board.support.T4Oracle.Entry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-015 (et SC-COMMENT-001) — notification {@code card_comment} écrite dans l'outbox dans
 * la transaction du commentaire ({@code NotificationRequested}, destination {@code
 * symfony-notifications}) : destinataires exacts dans l'ordre du contrat (assignés croissants,
 * créateur, mentionnés croissants ; auteur et doublons retirés), message exact (texte brut et coupe
 * à 80 lus dans l'oracle PHP), tableau et carte ; {@code CommentPosted} et {@code MemberMentioned}
 * en {@code HELD} ; aucun destinataire → aucun message ; plus de 500 → plusieurs messages.
 *
 * <p>Carte {@link T4Fixture#CARD} : créée par Bruno (2), assignée à Carla (3) et Marc (4).
 */
class CommentNotificationOutboxIT extends T4ApiTestBase {
  private static final String PREFIX_ALICE =
      "Alice Martin a commenté « " + T4Fixture.CARD_TITLE + " » : ";

  private static int idOf(JsonNode body) {
    return body.get("id").asInt();
  }

  // ------------------------------------------------------------------ destinataires

  @Test
  @DisplayName(
      "SC-COMMENT-015 — Carla mentionne Élodie (puce) et « @Dan Martin » (texte) : destinataires exacts [Marc, Bruno, Dan, Dan Martin, Élodie] (assignés, créateur, mentionnés croissants ; préfixe Dan compris)")
  void recipientsInContractOrder() {
    JsonNode body =
        ok(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p><span data-type=\"mention\" data-id=\""
                    + T4Fixture.ELODIE
                    + "\">@Élodie Ñúñez</span> t4-secret-voir @Dan Martin</p>"),
            201);
    List<JsonNode> messages = commentNotifications();
    assertThat(messages).hasSize(1);
    JsonNode n = messages.getFirst();
    assertThat(ints(n.get("recipientIds")))
        .containsExactly(
            Fixture.MARC, Fixture.BRUNO, T4Fixture.DAN, T4Fixture.DAN_MARTIN, T4Fixture.ELODIE);
    assertThat(n.get("type").asString()).isEqualTo("card_comment");
    assertThat(n.get("actorId").asInt()).isEqualTo(Fixture.CARLA);
    assertThat(n.get("boardId").asInt()).isEqualTo(T4Fixture.BOARD);
    assertThat(n.get("cardId").asInt()).isEqualTo(T4Fixture.CARD);
    assertThat(UUID.fromString(n.get("eventId").asString())).isNotNull();
    assertThat(n.get("message").asString())
        .startsWith("Carla Membre a commenté « " + T4Fixture.CARD_TITLE + " » : ");

    Map<String, Object> row = outbox("symfony-notifications").getFirst();
    assertThat(((Number) row.get("aggregate_id")).intValue()).isEqualTo(T4Fixture.BOARD);
    assertThat(row.get("event_id")).isEqualTo(n.get("eventId").asString());

    List<Map<String, Object>> mentioned = brokerEvents("MemberMentioned");
    assertThat(mentioned).hasSize(1);
    assertThat(mentioned.getFirst().get("status")).isEqualTo("HELD");
    JsonNode m = JSON.readTree(String.valueOf(mentioned.getFirst().get("payload")));
    assertThat(ints(m.get("mentionedUserIds")))
        .containsExactly(T4Fixture.DAN, T4Fixture.DAN_MARTIN, T4Fixture.ELODIE);
    assertThat(m.get("commentId").asInt()).isEqualTo(idOf(body));
    assertThat(m.get("cardId").asInt()).isEqualTo(T4Fixture.CARD);
    assertThat(m.get("boardId").asInt()).isEqualTo(T4Fixture.BOARD);
    assertThat(m.get("actorId").asInt()).isEqualTo(Fixture.CARLA);
    assertThat(m.get("version").asInt()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — CommentPosted écrit en HELD à chaque commentaire (attachmentIds vide sans fichier) ; aucun contenu dans l'événement")
  void commentPostedHeld() {
    JsonNode body = ok(t4.comment(alice(), T4Fixture.CARD_BY_ALICE, "<p>t4-secret-seule</p>"), 201);
    List<Map<String, Object>> posted = brokerEvents("CommentPosted");
    assertThat(posted).hasSize(1);
    assertThat(posted.getFirst().get("status")).isEqualTo("HELD");
    String payload = String.valueOf(posted.getFirst().get("payload"));
    assertThat(payload).doesNotContain(T4Fixture.SECRET_MARK);
    JsonNode p = JSON.readTree(payload);
    assertThat(p.get("type").asString()).isEqualTo("CommentPosted");
    assertThat(p.get("commentId").asInt()).isEqualTo(idOf(body));
    assertThat(p.get("cardId").asInt()).isEqualTo(T4Fixture.CARD_BY_ALICE);
    assertThat(p.get("boardId").asInt()).isEqualTo(T4Fixture.BOARD);
    assertThat(p.get("actorId").asInt()).isEqualTo(Fixture.ALICE);
    assertThat(p.get("attachmentIds").isArray()).isTrue();
    assertThat(p.get("attachmentIds")).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — aucun assigné et créateur = auteur, aucune mention : aucun message card_comment, aucun MemberMentioned")
  void noRecipientNoMessage() {
    assertStatus(t4.comment(alice(), T4Fixture.CARD_BY_ALICE, "<p>t4-secret-seule</p>"), 201);
    assertThat(commentNotifications()).isEmpty();
    assertThat(outbox("symfony-notifications")).isEmpty();
    assertThat(brokerEvents("MemberMentioned")).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — créateur NULL ignoré : seul le membre mentionné (Marc) est destinataire")
  void nullCreatorIgnored() {
    assertStatus(
        t4.comment(
            carla(),
            T4Fixture.CARD_NO_CREATOR,
            "<p><span data-id=\"" + Fixture.MARC + "\" data-type=\"mention\">@Marc</span></p>"),
        201);
    List<JsonNode> messages = commentNotifications();
    assertThat(messages).hasSize(1);
    assertThat(ints(messages.getFirst().get("recipientIds"))).containsExactly(Fixture.MARC);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — l'auteur qui se mentionne et est assigné n'est jamais destinataire ; un non-membre mentionné par puce est ignoré")
  void authorAndNonMemberExcluded() {
    assertStatus(
        t4.comment(
            marc(),
            T4Fixture.CARD,
            "<p><span data-type=\"mention\" data-id=\""
                + Fixture.MARC
                + "\">@Marc</span><span data-type=\"mention\" data-id=\""
                + Fixture.NADIA
                + "\">@Nadia</span> @Marc Membre</p>"),
        201);
    List<JsonNode> messages = commentNotifications();
    assertThat(messages).hasSize(1);
    assertThat(ints(messages.getFirst().get("recipientIds")))
        .containsExactly(Fixture.CARLA, Fixture.BRUNO);
    assertThat(brokerEvents("MemberMentioned")).as("seul l'auteur était mentionné").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — le créateur aussi assigné et mentionné n'apparaît qu'une fois, à sa première place")
  void duplicatesRemoved() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card_assignee (card_id, user_id) VALUES (?, ?)",
        T4Fixture.CARD,
        Fixture.BRUNO);
    assertStatus(
        t4.comment(
            alice(),
            T4Fixture.CARD,
            "<p><span data-type=\"mention\" data-id=\"2\">@Bruno</span> @Bruno Admin @Carla Membre</p>"),
        201);
    assertThat(ints(commentNotifications().getFirst().get("recipientIds")))
        .containsExactly(Fixture.BRUNO, Fixture.CARLA, Fixture.MARC);
  }

  // ------------------------------------------------------------------ message exact (oracle)

  static Stream<Entry> messageEntries() {
    return T4Oracle.entries().stream()
        .filter(Entry::ok)
        .filter(e -> List.of("plain", "entities", "width").contains(e.group()))
        .filter(e -> e.found().isEmpty())
        .filter(e -> e.context().authorId() == Fixture.ALICE);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("messageEntries")
  @DisplayName(
      "SC-COMMENT-015 — message exact « Alice Martin a commenté « titre » : <texte brut coupé à 80> » (texte brut et coupe lus dans l'oracle PHP)")
  void exactMessageFromOracle(Entry e) {
    String oraclePrefix = "Alice Martin a commenté « " + e.context().cardTitle() + " » : ";
    String oracleMessage = e.text("message");
    assertThat(oracleMessage).startsWith(oraclePrefix);
    String tail = oracleMessage.substring(oraclePrefix.length());

    assertStatus(t4.comment(alice(), T4Fixture.CARD, e.input()), 201);
    List<JsonNode> messages = commentNotifications();
    assertThat(messages).hasSize(1);
    assertThat(messages.getFirst().get("message").asString())
        .as("%s", e)
        .isEqualTo(PREFIX_ALICE + tail);
  }

  // ------------------------------------------------------------------ livraison

  @Test
  @DisplayName(
      "SC-COMMENT-015 — livraison : le corps envoyé à POST /internal/notifications est le message d'outbox, conforme au contrat, avec le secret")
  void deliveredBodyConforms() {
    assertStatus(t4.comment(carla(), T4Fixture.CARD, "<p>t4-secret-livré</p>"), 201);
    JsonNode stored = commentNotifications().getFirst();
    // JdbcOutbox livre déjà après commit (outboxDeliveryExecutor, TB12) : on attend la livraison.
    await().atMost(Duration.ofSeconds(10)).until(() -> !SymfonyStub.notifications().isEmpty());
    List<LoggedRequest> calls = SymfonyStub.notifications();
    assertThat(calls).as("nombre de livraisons").hasSize(1);
    OpenApiContracts.assertNotificationRequestConforms(
        calls.getFirst().getBodyAsString(), BOARD_TO_SYMFONY_SECRET);
    assertThat(calls.getFirst().getHeader("X-Internal-Secret")).isEqualTo(BOARD_TO_SYMFONY_SECRET);
    assertThat(JSON.readTree(calls.getFirst().getBodyAsString())).isEqualTo(stored);
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(outbox("symfony-notifications"))
                .singleElement()
                .satisfies(m -> {
                  assertThat(m.get("status")).isEqualTo("DELIVERED");
                  assertThat(m.get("event_id")).isEqualTo(stored.get("eventId").asString());
                }));
    assertThat(bean(DeliverPendingMessagesUseCase.class).deliverDue(50))
        .as("rien à relivrer")
        .isZero();
    assertThat(SymfonyStub.notifications()).as("aucune seconde livraison").hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — deux commentaires simultanés sur la même carte : deux commentaires, deux messages distincts")
  void twoSimultaneousComments() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<RawResponse>> futures = new ArrayList<>();
      for (String token : List.of(alice(), dan())) {
        futures.add(
            pool.submit(() -> {
              start.await();
              return raw(
                  "POST",
                  token,
                  "/api/cards/" + T4Fixture.CARD + "/comments",
                  content("<p>t4-secret-simultané</p>"));
            }));
      }
      start.countDown();
      for (Future<RawResponse> f : futures) {
        assertThat(f.get().status()).as(f.get().body()).isEqualTo(201);
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(commentNotifications()).hasSize(2);
    assertThat(commentNotifications().stream().map(n -> n.get("eventId").asString()).distinct())
        .hasSize(2);
    assertThat(brokerEvents("CommentPosted")).hasSize(2);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-015 — 602 destinataires (600 membres mentionnés) : deux messages, 500 puis 102, dans l'ordre du contrat")
  void moreThan500Recipients() {
    List<String> sql = new ArrayList<>();
    StringBuilder chips = new StringBuilder("<p>");
    for (int i = 0; i < 600; i++) {
      int id = 43001 + i;
      sql.add(
          "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
              + " VALUES ("
              + id
              + ", 'masse"
              + i
              + "@exemple.test', 'Masse "
              + i
              + "', 'x', '#64748b', '[]', '2026-11-01 09:00:00')");
      sql.add(
          "INSERT INTO taskora.board_member (id, role, favorite, joined_at, board_id, user_id)"
              + " VALUES ("
              + (44001 + i)
              + ", 'member', 0, '2026-12-01 09:00:00', "
              + T4Fixture.BOARD
              + ", "
              + id
              + ")");
      chips.append("<span data-type=\"mention\" data-id=\"").append(id).append("\">m</span>");
    }
    BoardDatabase.rootExecute(sql);
    assertStatus(t4.comment(carla(), T4Fixture.CARD, chips.append("</p>").toString()), 201);
    List<JsonNode> messages = commentNotifications();
    assertThat(messages).hasSize(2);
    List<Integer> all = new ArrayList<>(ints(messages.getFirst().get("recipientIds")));
    assertThat(all).hasSize(500);
    List<Integer> second = ints(messages.get(1).get("recipientIds"));
    assertThat(second).hasSize(102);
    all.addAll(second);
    List<Integer> expected = new ArrayList<>(List.of(Fixture.MARC, Fixture.BRUNO));
    for (int i = 0; i < 600; i++) {
      expected.add(43001 + i);
    }
    assertThat(all).containsExactlyElementsOf(expected);
    assertThat(messages.getFirst().get("message")).isEqualTo(messages.get(1).get("message"));
  }
}
