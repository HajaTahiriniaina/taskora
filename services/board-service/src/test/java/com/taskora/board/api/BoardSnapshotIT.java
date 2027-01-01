package com.taskora.board.api;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-MOB-030 et SC-MOB-033 — {@code GET /api/boards/{id}/snapshot} : chaque partie est, octet pour
 * octet, la réponse de {@code GET /api/boards/{id}} ou de {@code GET /api/cards/{id}} ; cartes
 * ouvertes des listes ouvertes seulement, dans l'ordre du tableau. Réponse validée par le contrat.
 */
class BoardSnapshotIT extends T2ApiTestBase {
  private static final String PATH = "/api/boards/" + T2Fixture.BOARD + "/snapshot";

  /** Complète le jeu T2 : auteur importé, créateur et déposant sans compte, textes, dates. */
  private static void completeData() {
    BoardDatabase.rootExecute(
        List.of(
            "UPDATE taskora.card SET created_by_id = NULL, cover = '#14b8a6', priority = 'urgent',"
                + " completed = 1, due_date = '2026-07-01 15:00:00',"
                + " description = '<p>Été « 😀 » — l’œuvre & \\\"cité\\\" \\\\ /</p>' WHERE id = 3002",
            "INSERT INTO taskora.comment (id, content, created_at, card_id, author_id,"
                + " external_author) VALUES"
                + " (6901, '<p>Nuit du changement d''heure</p>', '2026-10-25 02:30:00', 3002, 4, NULL),"
                + " (6902, '<p>Importé 😀</p>', '2026-03-29 03:30:00', 3002, 1, 'Zoé (Trello)'),"
                + " (6903, '<p>Même seconde, autre carte</p>', '2026-11-21 15:00:00', 3010, 3, NULL)",
            "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at,"
                + " card_id, uploader_id, comment_id, thumb_key, preview_key) VALUES"
                + " (5901, 'sans extension', 't2/5901.PDF', 'application/pdf', 7, '2026-11-20 10:13:00', 3002,"
                + " NULL, 6901, NULL, NULL)",
            "INSERT INTO taskora.checklist_item (id, content, done, position, card_id) VALUES"
                + " (6901, 'Doublon de position', 1, 0, 3002)",
            "INSERT INTO taskora.card_assignee (card_id, user_id) VALUES (3002, 4), (3002, 1)",
            "INSERT INTO taskora.card_label (card_id, label_id) VALUES (3002, 2403), (3002, 2401)",
            "INSERT INTO taskora.custom_field_value (id, value, card_id, field_id) VALUES"
                + " (2901, NULL, 3002, 2304), (2902, '12.50', 3002, 2303)"));
  }

  private static String text(Response r) {
    return new String(r.asByteArray(), StandardCharsets.UTF_8);
  }

  private static List<Integer> openCardsInOrder() {
    return BoardDatabase.query(
            "SELECT c.id FROM taskora.card c JOIN taskora.board_list l ON l.id = c.list_id"
                + " WHERE l.board_id = ? AND l.archived_at IS NULL AND l.deleted_at IS NULL"
                + " AND c.archived_at IS NULL AND c.deleted_at IS NULL"
                + " ORDER BY l.position, l.id, c.position, c.id",
            T2Fixture.BOARD)
        .stream()
        .map(row -> ((Number) row.get("id")).intValue())
        .toList();
  }

  private static List<Integer> ids(JsonNode cards) {
    List<Integer> ids = new ArrayList<>();
    cards.forEach(c -> ids.add(c.get("id").asInt()));
    return ids;
  }

  private String assembled(String token, int board, List<Integer> cards) {
    return "{\"board\":"
        + text(get(token, "/api/boards/" + board))
        + ",\"cards\":["
        + cards.stream()
            .map(id -> text(get(token, "/api/cards/" + id)))
            .collect(Collectors.joining(","))
        + "]}";
  }

  @Test
  @DisplayName(
      "SC-MOB-030 — jeu complet : la copie est l'assemblage, octet pour octet, des réponses de GET /api/boards/{id} et GET /api/cards/{id}")
  void isTheExactAssemblyOfBothRoutes() {
    completeData();

    Response r = get(member(), PATH);

    assertStatus(r, 200);
    List<Integer> cards = openCardsInOrder();
    assertThat(cards).hasSize(5 + 28 + 75).startsWith(3001, 3002);
    assertThat(text(r)).isEqualTo(assembled(member(), T2Fixture.BOARD, cards));

    // Le jeu porte bien chaque cas : l'égalité ci-dessus ne compare pas que du vide.
    JsonNode second = json(r).get("cards").get(1);
    assertThat(second.get("createdBy").isNull()).isTrue();
    assertThat(second.get("dueDate").asString()).isEqualTo("2026-07-01T15:00:00+00:00");
    assertThat(second.get("description").asString()).contains("😀", "l’œuvre");
    assertThat(second.at("/comments/0/author/external").asBoolean()).isFalse();
    assertThat(second.at("/comments/1/author/external").asBoolean()).isTrue();
    assertThat(second.at("/attachments")).hasSize(2);
    assertThat(second.at("/attachments/0/uploader").isNull()).isTrue();
    assertThat(second.get("customValues").size()).isEqualTo(2);
    assertThat(second.get("labelIds")).hasSize(2);
    assertThat(second.get("assignees")).hasSize(2);
    assertThat(json(r).at("/cards/0/coverImage").asString())
        .isEqualTo("/uploads/t2/thumb/photo-couverture.png");
    assertThat(json(r).at("/board/customFields")).hasSize(4);
  }

  @Test
  @DisplayName("SC-MOB-030 — rôle et favori sont ceux du lecteur, et l'ETag aussi")
  void dependsOnTheReader() {
    BoardDatabase.rootExecute(
        "UPDATE taskora.board_member SET favorite = 1 WHERE board_id = ? AND user_id = ?",
        T2Fixture.BOARD,
        Fixture.CARLA);

    Response owner = get(owner(), PATH);
    Response member = get(member(), PATH);

    assertThat(json(owner).at("/board/role").asString()).isEqualTo("owner");
    assertThat(json(owner).at("/board/favorite").asBoolean()).isFalse();
    assertThat(json(member).at("/board/role").asString()).isEqualTo("member");
    assertThat(json(member).at("/board/favorite").asBoolean()).isTrue();
    assertThat(owner.getHeader("ETag")).isNotEqualTo(member.getHeader("ETag"));
  }

  @Test
  @DisplayName(
      "SC-MOB-030 — en-têtes : type JSON, longueur exacte, ETag = empreinte du corps, private, no-cache, Vary")
  void headers() throws NoSuchAlgorithmException {
    Response r = get(member(), PATH);

    byte[] digest = MessageDigest.getInstance("SHA-256").digest(r.asByteArray());
    assertThat(r.getHeader("ETag"))
        .isEqualTo("\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest) + "\"");
    assertThat(r.getHeaders().getValues("Content-Type"))
        .isEqualTo(
            get(member(), "/api/boards/" + T2Fixture.BOARD).getHeaders().getValues("Content-Type"));
    assertThat(r.getHeaders().getValues("Cache-Control")).containsExactly("private, no-cache");
    assertThat(String.join(",", r.getHeaders().getValues("Vary"))).contains("Authorization");
    assertThat(r.getHeader("Pragma")).isNull();
    assertThat(r.getHeader("Expires")).isNull();
    assertThat(r.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(r.getHeader("Content-Length")).isEqualTo(String.valueOf(r.asByteArray().length));
  }

  @Test
  @DisplayName("SC-MOB-030 — HEAD : mêmes en-têtes, aucun corps")
  void head() {
    Response expected = get(member(), PATH);

    Response r =
        given()
            .baseUri("http://localhost")
            .port(port)
            .header("Authorization", "Bearer " + member())
            .head(PATH);

    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.asByteArray()).isEmpty();
    for (String name : List.of("ETag", "Content-Length", "Content-Type", "Cache-Control")) {
      assertThat(r.getHeader(name)).as(name).isEqualTo(expected.getHeader(name));
    }
  }

  @Test
  @DisplayName("SC-MOB-030 — tableau sans liste ni carte : cards est un tableau vide")
  void emptyBoard() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.board (id, title, description, background, created_at, owner_id,"
            + " card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES (2990, 'Vide', NULL,"
            + " 'ocean', '2026-11-01 09:00:00', 1, 0, 1, NULL, NULL)");
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.board_member (id, role, favorite, joined_at, board_id, user_id)"
            + " VALUES (29901, 'owner', 0, '2026-11-01 09:00:00', 2990, 1)");

    Response r = get(owner(), "/api/boards/2990/snapshot");

    assertStatus(r, 200);
    assertThat(text(r)).isEqualTo(assembled(owner(), 2990, List.of()));
  }

  @Test
  @DisplayName("SC-MOB-030 — lire une copie n'écrit rien")
  void writesNothing() {
    assertNoWrites(() -> assertStatus(get(member(), PATH), 200));
  }

  @Test
  @DisplayName(
      "SC-MOB-033 — cartes archivées, à la corbeille, ou d'une liste archivée ou à la corbeille : absentes")
  void leavesOutWhatIsNotOpen() {
    JsonNode cards = json(get(member(), PATH)).get("cards");

    assertThat(ids(cards))
        .isEqualTo(openCardsInOrder())
        .doesNotContain(3006, 3007, 3008, 3009, 3310, 3311, 3312, 3320, 3321, 3322, 3323)
        .doesNotContain(3101, 3201);

    assertStatus(post(member(), "/api/cards/3003/archive", null), 200);
    assertStatus(delete(member(), "/api/cards/3004"), 204);
    assertStatus(post(member(), "/api/lists/" + T2Fixture.LIST_BIG + "/archive", null), 200);

    assertThat(ids(json(get(member(), PATH)).get("cards")))
        .hasSize(3 + 28)
        .doesNotContain(3003, 3004, 4001)
        .isEqualTo(openCardsInOrder());
  }
}
