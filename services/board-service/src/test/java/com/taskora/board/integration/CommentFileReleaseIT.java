package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.in.DeliverPendingMessagesUseCase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.StorageReleaseStub;
import com.taskora.board.support.SymfonyStub;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-009 révisé, SC-COMMENT-024 — fichiers d'un commentaire supprimé : message {@code
 * StorageKeysReleased} exact dans la transaction, clés des pièces jointes et clés citées, chaque
 * usage ailleurs (tout tableau, corbeille et archives comprises) conserve le fichier, le fichier
 * d'autrui n'est jamais libéré, stockage en panne → 204 puis rejeu.
 */
@Import(SqlCounter.class)
class CommentFileReleaseIT extends T4ApiTestBase {
  private static final String PHOTO_ID = "42a0000000000000000000000000c501";
  private static final String PHOTO_PREFIX = "2026/12/" + PHOTO_ID;
  private static final String THUMB = T4Fixture.fileKey(801, "thumb.webp");
  private static final String PREVIEW = T4Fixture.fileKey(802, "apercu.pdf");
  private static final String OTHER = T4Fixture.fileKey(803, "autre.pdf");

  private static List<Map<String, Object>> messages() {
    return outbox("symfony-storage");
  }

  private static List<String> releasedKeys() {
    List<String> keys = new ArrayList<>();
    for (JsonNode payload : outboxPayloads("symfony-storage")) {
      payload.get("keys").forEach(k -> keys.add(k.asString()));
    }
    return keys;
  }

  private static void content(int comment, String html) {
    BoardDatabase.rootExecute("UPDATE taskora.comment SET content = ? WHERE id = ?", html, comment);
  }

  private static String link(String key) {
    return "<a href=\"/uploads/" + key + "\">f</a>";
  }

  private void deleteFiles() {
    assertStatus(t4.deleteComment(carla(), T4Fixture.COMMENT_FILES), 204);
    assertThat(commentRow(T4Fixture.COMMENT_FILES)).isNull();
    assertThat(attachmentsOfComment(T4Fixture.COMMENT_FILES)).isEmpty();
  }

  // ------------------------------------------------------------------ message

  @Test
  @DisplayName(
      "SC-COMMENT-024 — message d'outbox exact : original, miniature et aperçu de chaque pièce jointe, une fois ; aucun appel pendant la requête")
  void exactMessage() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.attachment SET thumb_key = ? WHERE id = ?", THUMB, T4Fixture.ATT_PHOTO);
    BoardDatabase.rootExecute(
        "UPDATE taskora.attachment SET preview_key = ? WHERE id = ?", PREVIEW, T4Fixture.ATT_PLAN);
    long before = BoardDatabase.outboxCount();

    deleteFiles();

    assertThat(BoardDatabase.outboxCount()).isEqualTo(before + 1);
    Map<String, Object> m = messages().getFirst();
    assertThat(m.get("type")).isEqualTo("StorageKeysReleased");
    assertThat(((Number) m.get("aggregate_id")).intValue()).isEqualTo(T4Fixture.BOARD);
    assertThat(m.get("status")).isEqualTo("PENDING");
    assertThat(((Number) m.get("attempts")).intValue()).isZero();
    JsonNode payload = json(String.valueOf(m.get("payload")));
    assertThat(payload.propertyNames()).containsExactlyInAnyOrder("eventId", "keys");
    assertThat(payload.get("eventId").asString()).isEqualTo(String.valueOf(m.get("event_id")));
    assertThat(releasedKeys())
        .containsExactly(T4Fixture.KEY_PHOTO, THUMB, T4Fixture.KEY_PLAN, PREVIEW);
    assertThat(SymfonyStub.server().getAllServeEvents()).as("aucun appel").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — pièce jointe déjà supprimée par l'utilisateur : le fichier encore cité par le commentaire est libéré")
  void attachmentAlreadyDeleted() {
    BoardDatabase.rootExecute(
        "DELETE FROM taskora.attachment WHERE id IN (?, ?)",
        T4Fixture.ATT_PHOTO,
        T4Fixture.ATT_PLAN);
    deleteFiles();
    assertThat(releasedKeys()).containsExactly(T4Fixture.KEY_PHOTO, T4Fixture.KEY_PLAN);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — commentaire importé de Trello (auteur externe) : supprimé par un gestionnaire, ses fichiers sont libérés")
  void importedComment() {
    content(T4Fixture.COMMENT_EXTERNAL, "<p>t4-secret " + link(OTHER) + "</p>");
    assertStatus(t4.deleteComment(admin(), T4Fixture.COMMENT_EXTERNAL), 204);
    assertThat(releasedKeys()).containsExactly(OTHER);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — 60 fichiers cités : 60 clés publiées, et une seule requête de recherche des usages")
  void sixtyFilesOneLookup() {
    List<String> keys =
        IntStream.rangeClosed(1, 60).mapToObj(n -> T4Fixture.imageKey(900 + n)).toList();
    content(
        T4Fixture.COMMENT_CARLA,
        "<p>" + String.join("", keys.stream().map(CommentFileReleaseIT::link).toList()) + "</p>");
    SqlCounter.reset();
    assertStatus(t4.deleteComment(carla(), T4Fixture.COMMENT_CARLA), 204);
    assertThat(SqlCounter.statements().stream().filter(s -> s.contains("checklist_item")))
        .hasSize(1);
    assertThat(releasedKeys()).containsExactlyElementsOf(keys);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-009 — commentaire sans fichier : aucun message, aucune recherche d'usages")
  void withoutFile() {
    long before = BoardDatabase.outboxCount();
    SqlCounter.reset();
    assertStatus(t4.deleteComment(carla(), T4Fixture.COMMENT_CARLA), 204);
    assertThat(BoardDatabase.outboxCount()).isEqualTo(before);
    assertThat(SqlCounter.statements()).noneMatch(s -> s.contains("checklist_item"));
  }

  // ------------------------------------------------------------------ usages ailleurs

  private static Arguments use(String label, String sql, Object... args) {
    return Arguments.of(label, sql, args);
  }

  private static String cite() {
    return "voir /uploads/" + T4Fixture.KEY_PHOTO;
  }

  /** Texte JSON écrit par Symfony : barres obliques échappées ({@code \/}). */
  private static String escapedJson() {
    return "\"voir \\/uploads\\/" + T4Fixture.KEY_PHOTO.replace("/", "\\/") + "\"";
  }

  private static String attachmentRow(String columns) {
    return "INSERT INTO taskora.attachment (id, name, mime_type, size, created_at, card_id,"
        + " storage_key, "
        + columns
        + ") VALUES (48001, 'x', 'image/png', 1, '2026-12-01 11:00:00', 42307, '"
        + OTHER
        + "', ?)";
  }

  static Stream<Arguments> usesElsewhere() {
    String comment = "UPDATE taskora.comment SET content = ? WHERE id = ?";
    String card = "UPDATE taskora.card SET description = ? WHERE id = ?";
    return Stream.of(
        use(
            "attachment.storage_key (même objet, autre nom)",
            "INSERT INTO taskora.attachment (id, name, mime_type, size, created_at, card_id,"
                + " storage_key) VALUES (48001, 'x', 'image/png', 1, '2026-12-01 11:00:00', 42307,"
                + " ?)",
            PHOTO_PREFIX + "/copie.png"),
        use("attachment.thumb_key", attachmentRow("thumb_key"), T4Fixture.KEY_PHOTO),
        use("attachment.preview_key", attachmentRow("preview_key"), T4Fixture.KEY_PHOTO),
        use("comment, même carte", comment, cite(), T4Fixture.COMMENT_TEXT),
        use("comment, autre tableau", comment, cite(), T4Fixture.COMMENT_BOARD_B),
        use("comment, carte archivée", comment, cite(), T4Fixture.COMMENT_ON_ARCHIVED),
        use("comment, carte supprimée", comment, cite(), T4Fixture.COMMENT_ON_TRASHED_CARD),
        use("comment, liste supprimée", comment, cite(), T4Fixture.COMMENT_IN_TRASHED_LIST),
        use("comment, tableau supprimé", comment, cite(), T4Fixture.COMMENT_IN_TRASHED_BOARD),
        use("comment, préfixe seul", comment, "x" + PHOTO_PREFIX + "x", T4Fixture.COMMENT_BOARD_B),
        use("card.description, même carte", card, cite(), T4Fixture.CARD_LEGACY),
        use("card.description, autre tableau", card, cite(), T4Fixture.CARD_B),
        use("card.description, archivée", card, cite(), T4Fixture.CARD_ARCHIVED),
        use("card.description, corbeille", card, cite(), T4Fixture.CARD_TRASHED),
        use("card.description, liste supprimée", card, cite(), T4Fixture.CARD_IN_TRASHED_LIST),
        use("card.description, tableau supprimé", card, cite(), T4Fixture.CARD_IN_TRASHED_BOARD),
        use("card.title", "UPDATE taskora.card SET title = ? WHERE id = 42307", cite()),
        use(
            "board.description",
            "UPDATE taskora.board SET description = ? WHERE id = 42102",
            cite()),
        use("board.title", "UPDATE taskora.board SET title = ? WHERE id = 42102", cite()),
        use("board_list.title", "UPDATE taskora.board_list SET title = ? WHERE id = 42203", cite()),
        use(
            "checklist_item.content",
            "INSERT INTO taskora.checklist_item (content, done, position, card_id)"
                + " VALUES (?, 0, 0, 42307)",
            cite()),
        use(
            "custom_field.name",
            "INSERT INTO taskora.custom_field (name, type, options, show_on_card, position,"
                + " board_id) VALUES (?, 'text', '[]', 0, 0, 42102)",
            cite()),
        use(
            "custom_field.options (JSON échappé)",
            "INSERT INTO taskora.custom_field (name, type, options, show_on_card, position,"
                + " board_id) VALUES ('c', 'select', ?, 0, 0, 42102)",
            "[" + escapedJson() + "]"),
        use(
            "label.name",
            "INSERT INTO taskora.label (name, color, board_id) VALUES (?, 'red', 42102)",
            "/uploads/" + T4Fixture.KEY_PHOTO),
        use(
            "activity.data (JSON échappé)",
            "INSERT INTO taskora.activity (type, data, created_at, card_id)"
                + " VALUES ('checklist_added', ?, '2026-12-01 11:00:00', 42307)",
            "{\"item\":" + escapedJson() + "}"),
        use(
            "trello_import_file.url",
            "UPDATE taskora.trello_import_file SET url = ? WHERE id = 42601",
            "https://taskora.exemple.test/uploads/" + T4Fixture.KEY_PHOTO));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("usesElsewhere")
  @DisplayName(
      "SC-COMMENT-024 — fichier encore utilisé ailleurs : gardé ; l'autre fichier du commentaire est libéré")
  void usedElsewhereKept(String label, String sql, Object[] args) {
    BoardDatabase.rootExecute(sql, args);
    deleteFiles();
    assertThat(releasedKeys()).as(label).containsExactly(T4Fixture.KEY_PLAN);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — custom_field_value.value (JSON échappé) : fichier gardé, l'autre libéré")
  void usedInCustomFieldValueKept() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.custom_field (id, name, type, options, show_on_card, position,"
            + " board_id) VALUES (48101, 'c', 'text', '[]', 0, 0, 42102)");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.custom_field_value (value, card_id, field_id) VALUES (?, 42307, 48101)",
        escapedJson());
    deleteFiles();
    assertThat(releasedKeys()).containsExactly(T4Fixture.KEY_PLAN);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — fichier d'autrui cité puis commentaire supprimé : jamais libéré (pièce jointe, casse différente, description, autre tableau)")
  void foreignFileNeverReleased() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.card SET description = ? WHERE id = ?",
        "<p><img src=\"/uploads/" + OTHER + "\"></p>",
        T4Fixture.CARD_B);
    content(
        T4Fixture.COMMENT_CARLA,
        "<p>"
            + link(T4Fixture.KEY_KNOWN)
            + link(T4Fixture.KEY_REPORT_OTHER_CASE)
            + link(OTHER)
            + link(T4Fixture.KEY_PHOTO)
            + "</p>");
    long before = BoardDatabase.outboxCount();
    long attachments = attachmentCount();
    assertStatus(t4.deleteComment(carla(), T4Fixture.COMMENT_CARLA), 204);
    assertThat(BoardDatabase.outboxCount()).as("aucun message").isEqualTo(before);
    assertThat(attachmentCount()).isEqualTo(attachments);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — deux commentaires citent le même fichier : gardé à la première suppression, libéré à la seconde")
  void releasedWithLastUse() {
    content(T4Fixture.COMMENT_CARLA, "<p>" + link(OTHER) + "</p>");
    content(T4Fixture.COMMENT_DAN, "<p>" + link(OTHER) + "</p>");
    assertStatus(t4.deleteComment(carla(), T4Fixture.COMMENT_CARLA), 204);
    assertThat(messages()).isEmpty();
    assertStatus(t4.deleteComment(dan(), T4Fixture.COMMENT_DAN), 204);
    assertThat(releasedKeys()).containsExactly(OTHER);
  }

  // ------------------------------------------------------------------ refus, annulation,
  // concurrence

  @Test
  @DisplayName("SC-COMMENT-024 — refus (403, 404) sur un commentaire à fichiers : aucun message")
  void refusals() {
    assertNoWrites(() -> assertStatus(t4.deleteComment(member2(), T4Fixture.COMMENT_FILES), 403));
    assertNoWrites(() -> assertStatus(t4.deleteComment(nonMember(), T4Fixture.COMMENT_FILES), 404));
    assertThat(messages()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-024 — panne à l'écriture du message : 500, commentaire et pièces jointes intacts, aucun message ; puis 204")
  void rollback() {
    BoardDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER board.t4_release BEFORE INSERT ON board.outbox_message FOR EACH ROW"
                + " SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne injectée'"));
    try {
      assertThat(raw("DELETE", carla(), "/api/comments/" + T4Fixture.COMMENT_FILES, null).status())
          .isEqualTo(500);
    } finally {
      BoardDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS board.t4_release"));
    }
    assertThat(commentRow(T4Fixture.COMMENT_FILES)).isNotNull();
    assertThat(attachmentsOfComment(T4Fixture.COMMENT_FILES)).hasSize(2);
    assertThat(messages()).isEmpty();
    deleteFiles();
    assertThat(messages()).hasSize(1);
  }

  @Test
  @DisplayName("SC-COMMENT-024 — deux suppressions simultanées : 204 et 404, un seul message")
  void concurrentDeletes() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    List<Integer> statuses = new ArrayList<>();
    try {
      List<Future<RawResponse>> futures = new ArrayList<>();
      for (String token : List.of(carla(), owner())) {
        futures.add(
            pool.submit(() -> {
              start.await();
              return raw("DELETE", token, "/api/comments/" + T4Fixture.COMMENT_FILES, null);
            }));
      }
      start.countDown();
      for (Future<RawResponse> f : futures) {
        statuses.add(f.get().status());
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(statuses).containsExactlyInAnyOrder(204, 404);
    assertThat(messages()).hasSize(1);
  }

  // ------------------------------------------------------------------ stockage en panne

  @Test
  @DisplayName(
      "SC-COMMENT-024 — stockage en panne : 204, message gardé, puis rejoué à l'identique et livré")
  void storageDownThenReplayed() {
    DeliverPendingMessagesUseCase relay = bean(DeliverPendingMessagesUseCase.class);
    StorageReleaseStub.raw(503, "{\"error\":\"x\"}", 0);
    deleteFiles();
    relay.deliverDue(50);
    Map<String, Object> pending = messages().getFirst();
    assertThat(pending.get("status")).isEqualTo("PENDING");
    assertThat(((Number) pending.get("attempts")).intValue()).isOne();
    assertThat(pending.get("available_at")).isInstanceOf(LocalDateTime.class);

    StorageReleaseStub.ok(2, 0);
    CLOCK.advance(Duration.ofMinutes(5));
    relay.deliverDue(50);
    assertThat(messages()).hasSize(1);
    assertThat(messages().getFirst().get("status")).isEqualTo("DELIVERED");
    List<JsonNode> bodies = StorageReleaseStub.bodies();
    assertThat(bodies).hasSize(2);
    assertThat(bodies.get(1)).as("même eventId, mêmes clés").isEqualTo(bodies.getFirst());
    assertThat(bodies.get(1)).isEqualTo(json(String.valueOf(pending.get("payload"))));
  }
}
