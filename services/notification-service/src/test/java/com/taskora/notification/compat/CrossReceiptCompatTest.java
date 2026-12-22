package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.NOTIFICATION;
import static com.taskora.notification.compat.NotifCompatStack.SYMFONY;
import static com.taskora.notification.compat.NotifCompatStack.as;
import static com.taskora.notification.compat.NotifCompatStack.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-027 (critique) — reçu commun entre le vrai Symfony et le vrai notification-service
 * (passe A3, amonts appelés directement) ; SC-NOTIF-029 et 031, volet T3.
 */
@Tag("compat")
class CrossReceiptCompatTest {
  private static final String ONE = "{\"created\":1}";
  private static final String NONE = "{\"created\":0}";

  private static Account alice;

  @BeforeAll
  static void account() {
    alice = NotifCompatStack.register("Alice Reçu T3");
  }

  private static Response create(String backend, Account to, String eventId) {
    String body =
        "{\"eventId\":\""
            + eventId
            + "\",\"type\":\"card_comment\",\"actorId\":"
            + alice.id()
            + ",\"recipientIds\":["
            + to.id()
            + "],\"message\":\"t3-compat-croisé\"}";
    return T3MirrorSeed.post(backend, "good", body.getBytes(StandardCharsets.UTF_8), alice);
  }

  private static void assertAnswer(Response r, String expected) {
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    assertThat(r.asString()).isEqualTo(expected);
  }

  private static long notifications(Account to) {
    return NotifCompatStack.count(
        "SELECT COUNT(*) FROM taskora.notification WHERE recipient_id = " + to.id());
  }

  private static long receipts(String eventId) {
    return NotifCompatStack.count(
        "SELECT COUNT(*) FROM taskora.internal_event_receipt WHERE event_id = "
            + NotifCompatStack.lit(eventId));
  }

  @Test
  @DisplayName("SC-NOTIF-027 Java validé puis Symfony : {created:0}")
  void javaThenSymfony() {
    Account bob = NotifCompatStack.register("Bob Reçu 1");
    String eventId = UUID.randomUUID().toString();
    assertAnswer(create(NOTIFICATION, bob, eventId), ONE);
    assertAnswer(create(SYMFONY, bob, eventId), NONE);
    assertThat(notifications(bob)).isEqualTo(1);
    assertThat(receipts(eventId)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-NOTIF-027 Symfony validé puis Java : {created:0}")
  void symfonyThenJava() {
    Account bob = NotifCompatStack.register("Bob Reçu 2");
    String eventId = UUID.randomUUID().toString();
    assertAnswer(create(SYMFONY, bob, eventId), ONE);
    assertAnswer(create(NOTIFICATION, bob, eventId), NONE);
    assertThat(notifications(bob)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-NOTIF-027 eventId en majuscules d'un côté, minuscules de l'autre")
  void caseOfTheEventId() {
    Account bob = NotifCompatStack.register("Bob Reçu 3");
    String first = UUID.randomUUID().toString();
    assertAnswer(create(SYMFONY, bob, first.toUpperCase(Locale.ROOT)), ONE);
    assertAnswer(create(NOTIFICATION, bob, first), NONE);
    String second = UUID.randomUUID().toString();
    assertAnswer(create(NOTIFICATION, bob, second.toUpperCase(Locale.ROOT)), ONE);
    assertAnswer(create(SYMFONY, bob, second), NONE);
    assertThat(notifications(bob)).isEqualTo(2);
  }

  /** Lance les appels au même instant et rend leurs réponses dans l'ordre. */
  private static List<Response> together(List<String> backends, Account to, List<String> events)
      throws InterruptedException, ExecutionException {
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService pool = Executors.newFixedThreadPool(backends.size())) {
      List<Future<Response>> calls = new ArrayList<>();
      for (int i = 0; i < backends.size(); i++) {
        String backend = backends.get(i);
        String eventId = events.get(i);
        calls.add(
            pool.submit(() -> {
              start.await();
              return create(backend, to, eventId);
            }));
      }
      start.countDown();
      List<Response> out = new ArrayList<>();
      for (Future<Response> call : calls) {
        out.add(call.get());
      }
      return out;
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-027 25 fois Symfony et Java en même temps sur le même eventId : une seule création")
  void simultaneousPairs() throws InterruptedException, ExecutionException {
    Account bob = NotifCompatStack.register("Bob Reçu 4");
    for (int i = 0; i < 25; i++) {
      String eventId = UUID.randomUUID().toString();
      List<Response> answers =
          together(List.of(SYMFONY, NOTIFICATION), bob, List.of(eventId, eventId));
      assertThat(answers).extracting(Response::statusCode).containsOnly(200);
      assertThat(answers).extracting(Response::asString).containsExactlyInAnyOrder(ONE, NONE);
      assertThat(notifications(bob)).isEqualTo(i + 1L);
    }
  }

  @Test
  @DisplayName("SC-NOTIF-027 20 livraisons simultanées réparties sur les deux : une création")
  void twentySimultaneousDeliveries() throws InterruptedException, ExecutionException {
    Account bob = NotifCompatStack.register("Bob Reçu 5");
    String eventId = UUID.randomUUID().toString();
    List<String> backends = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      backends.add(i % 2 == 0 ? SYMFONY : NOTIFICATION);
    }
    List<Response> answers = together(backends, bob, java.util.Collections.nCopies(20, eventId));
    assertThat(answers).extracting(Response::statusCode).containsOnly(200);
    assertThat(answers).extracting(Response::asString).filteredOn(ONE::equals).hasSize(1);
    assertThat(answers).extracting(Response::asString).filteredOn(NONE::equals).hasSize(19);
    assertThat(notifications(bob)).isEqualTo(1);
    assertThat(receipts(eventId)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-NOTIF-031 Symfony et Java créent en parallèle des événements distincts")
  void parallelDistinctEvents() throws InterruptedException, ExecutionException {
    Account bob = NotifCompatStack.register("Bob Reçu 6");
    List<String> backends = new ArrayList<>();
    List<String> events = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      backends.add(i % 2 == 0 ? SYMFONY : NOTIFICATION);
      events.add(UUID.randomUUID().toString());
    }
    assertThat(together(backends, bob, events)).extracting(Response::asString).containsOnly(ONE);
    assertThat(notifications(bob)).isEqualTo(20);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-029 créée par notification-service : lue, marquée et supprimée par Symfony")
  void createdByServiceHandledBySymfony() {
    Account bob = NotifCompatStack.register("Bob Reçu 7");
    assertAnswer(create(NOTIFICATION, bob, UUID.randomUUID().toString()), ONE);

    Response symfony = as(SYMFONY, bob).get("/api/notifications");
    assertThat(symfony.statusCode()).isEqualTo(200);
    JsonNode list = json(symfony);
    assertThat(json(as(NOTIFICATION, bob).get("/api/notifications"))).isEqualTo(list);
    assertThat(list.get("unread").asInt()).isEqualTo(1);
    int id = list.get("items").get(0).get("id").asInt();
    Response read = as(SYMFONY, bob).post("/api/notifications/" + id + "/read");
    assertThat(read.statusCode()).isEqualTo(200);
    assertThat(json(read).get("read").asBoolean()).isTrue();
    assertThat(
            json(as(NOTIFICATION, bob).get("/api/notifications/unread-count"))
                .get("unread")
                .asInt())
        .isZero();
    assertThat(as(SYMFONY, bob).delete("/api/notifications/" + id).statusCode()).isEqualTo(204);
    assertThat(notifications(bob)).isZero();
  }
}
