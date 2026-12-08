package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.Fixture;
import com.taskora.board.support.Json;
import com.taskora.board.support.LotBHtmlTrees;
import com.taskora.board.support.StorageInspectionStub;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import io.restassured.response.Response;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-001, SC-COMMENT-010 — {@code POST /api/cards/{id}/comments} : 201 et corps exact
 * ({@code CommentCreated}, validé par le contrat), ligne {@code comment} (heure murale de Paris,
 * {@code external_author} NULL), aucune activité pour le commentaire lui-même, aucun appel au
 * stockage sans fichier ; carte archivée commentable ; tout membre ; relecture dans la fiche ;
 * contenu jamais journalisé en {@code INFO}.
 *
 * <p>Horloge : {@link Fixture#NOW} = 2026-11-27T10:00:00Z = 11:00:00 à Paris.
 */
@ExtendWith(OutputCaptureExtension.class)
class AddCommentIT extends T4ApiTestBase {
  private static final String CREATED_AT = "2026-11-27T11:00:00+01:00";
  private static final LocalDateTime PARIS_NOW = LocalDateTime.of(2026, 11, 27, 11, 0, 0);

  private static Map<String, Object> expectedBody(
      int id, String content, Map<String, Object> author) {
    Map<String, Object> b = new LinkedHashMap<>();
    b.put("id", id);
    b.put("content", content);
    b.put("author", author);
    b.put("createdAt", CREATED_AT);
    b.put("attachments", List.of());
    return b;
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — Carla commente une carte : 201, corps exact (contenu stocké, auteur, createdAt de Paris, attachments []), ligne comment exacte")
  void memberComments() {
    long activitiesBefore = lastActivityId();
    Response r =
        t4.comment(carla(), T4Fixture.CARD, "<p>t4-secret-Bonjour <strong>équipe</strong></p>");
    JsonNode body = ok(r, 201);
    int id = body.get("id").asInt();
    assertThat(id).isGreaterThan(T4Fixture.COMMENT_DAN);
    String stored = body.get("content").asString();
    assertThat(
            LotBHtmlTrees.firstDifference(
                "<p>t4-secret-Bonjour <strong>équipe</strong></p>", stored))
        .as("contenu stocké : même arbre (B-ADR-7 point 4)")
        .isNull();
    assertThat(body).isEqualTo(JSON.readTree(Json.write(expectedBody(id, stored, carlaSummary()))));

    Map<String, Object> row = commentRow(id);
    assertThat(row).isNotNull();
    assertThat(row.get("content")).as("la réponse porte le contenu stocké").isEqualTo(stored);
    assertThat(row.get("created_at")).isEqualTo(PARIS_NOW);
    assertThat(((Number) row.get("card_id")).intValue()).isEqualTo(T4Fixture.CARD);
    assertThat(((Number) row.get("author_id")).intValue()).isEqualTo(Fixture.CARLA);
    assertThat(row.get("external_author")).isNull();

    assertThat(activitiesAfter(activitiesBefore))
        .as("aucune activité pour le commentaire lui-même")
        .isEmpty();
    assertThat(StorageInspectionStub.calls()).as("aucun fichier : aucune inspection").isEmpty();
    assertThat(attachmentsOfComment(id)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — HTML nettoyé avant stockage (script retiré, rel et target forcés) : la réponse et la ligne portent le contenu stocké")
  void contentIsSanitizedBeforeStorage() {
    JsonNode body =
        ok(
            t4.comment(
                carla(),
                T4Fixture.CARD,
                "<p>t4-secret-x<script>alert(1)</script> <a href=\"https://exemple.test/a\""
                    + " onclick=\"alert(1)\">lien</a></p>"),
            201);
    String content = body.get("content").asString();
    assertThat(content)
        .doesNotContain("script")
        .doesNotContain("onclick")
        .contains("rel=\"noopener noreferrer\"")
        .contains("target=\"_blank\"");
    assertThat(commentRow(body.get("id").asInt()).get("content")).isEqualTo(content);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — texte non HTML (Markdown hérité) stocké tel quel après le trim de PHP")
  void plainTextStoredAsIs() {
    JsonNode body =
        ok(t4.comment(carla(), T4Fixture.CARD, "  **t4-secret-gras** <b>pas du HTML</b>\n"), 201);
    assertThat(body.get("content").asString()).isEqualTo("**t4-secret-gras** <b>pas du HTML</b>");
  }

  @ParameterizedTest(name = "jeton {0}")
  @ValueSource(strings = {"owner", "admin", "member", "member2", "dan"})
  @DisplayName("SC-COMMENT-001 — tout membre (owner, admin, member) peut commenter : 201")
  void everyMemberCanComment(String who) {
    String token =
        switch (who) {
          case "owner" -> owner();
          case "admin" -> admin();
          case "member" -> member();
          case "member2" -> member2();
          default -> dan();
        };
    assertStatus(t4.comment(token, T4Fixture.CARD_BLANK, "<p>t4-secret-" + who + "</p>"), 201);
    assertThat(comments(T4Fixture.CARD_BLANK)).hasSize(1);
  }

  @Test
  @DisplayName("SC-COMMENT-001 — carte archivée : commenter reste permis (parité), 201")
  void archivedCardCanBeCommented() {
    JsonNode body =
        ok(t4.comment(carla(), T4Fixture.CARD_ARCHIVED, "<p>t4-secret-archivée</p>"), 201);
    assertThat(commentRow(body.get("id").asInt()).get("card_id"))
        .satisfies(v -> assertThat(((Number) v).intValue()).isEqualTo(T4Fixture.CARD_ARCHIVED));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — le commentaire créé est relu dans la fiche de la carte (même id, contenu, auteur, date) et compté")
  void createdCommentIsReadBack() {
    JsonNode created = ok(t4.comment(marc(), T4Fixture.CARD_BLANK, "<p>t4-secret-relu</p>"), 201);
    JsonNode card = ok(t2.getCard(marc(), T4Fixture.CARD_BLANK), 200);
    assertThat(card.get("commentCount").asInt()).isEqualTo(1);
    JsonNode readBack = card.get("comments").get(0);
    assertThat(readBack.get("id").asInt()).isEqualTo(created.get("id").asInt());
    assertThat(readBack.get("content")).isEqualTo(created.get("content"));
    assertThat(readBack.get("author")).isEqualTo(created.get("author"));
    assertThat(readBack.get("createdAt")).isEqualTo(created.get("createdAt"));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-010 — commentaire importé de Trello : auteur externe relu dans la fiche (id 0, nom, external), non-régression T2")
  void externalAuthorReadBack() {
    JsonNode card = ok(t2.getCard(owner(), T4Fixture.CARD_LEGACY), 200);
    JsonNode external = null;
    for (JsonNode c : card.get("comments")) {
      if (c.get("id").asInt() == T4Fixture.COMMENT_EXTERNAL) {
        external = c;
      }
    }
    assertThat(external).isNotNull();
    Map<String, Object> author = new LinkedHashMap<>();
    author.put("id", 0);
    author.put("name", T4Fixture.EXTERNAL_AUTHOR);
    author.put("email", "");
    author.put("avatarColor", "#94a3b8");
    author.put("external", true);
    assertThat(external.get("author")).isEqualTo(JSON.readTree(Json.write(author)));
    assertThat(external.get("createdAt").asString()).isEqualTo("2026-07-14T09:15:00+02:00");
  }

  @Test
  @DisplayName(
      "SC-COMMENT-010 — un commentaire posté par board-service sur une carte à commentaires hérités (texte, Markdown, externe) ne modifie pas ces derniers")
  void legacyCommentsUntouched() {
    List<Map<String, Object>> before = comments(T4Fixture.CARD_LEGACY);
    assertStatus(t4.comment(owner(), T4Fixture.CARD_LEGACY, "<p>t4-secret-nouveau</p>"), 201);
    List<Map<String, Object>> after = comments(T4Fixture.CARD_LEGACY);
    assertThat(after).hasSize(before.size() + 1);
    assertThat(after.subList(0, before.size())).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — l'heure de la ligne suit l'horloge injectée (heure murale de Paris, heure d'été)")
  void createdAtFollowsTheClock() {
    CLOCK.set(java.time.Instant.parse("2026-07-01T08:30:15Z"));
    JsonNode body = ok(t4.comment(carla(), T4Fixture.CARD_BLANK, "<p>t4-secret-été</p>"), 201);
    assertThat(body.get("createdAt").asString()).isEqualTo("2026-07-01T10:30:15+02:00");
    assertThat(commentRow(body.get("id").asInt()).get("created_at"))
        .isEqualTo(LocalDateTime.of(2026, 7, 1, 10, 30, 15));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 — sans fichier, Symfony injoignable pour le stockage : 201 quand même (aucun appel)")
  void noFileNoInspectionEvenIfStorageDown() {
    StorageInspectionStub.raw(500, "{\"error\":\"Erreur interne du serveur.\"}", 0);
    assertStatus(
        t4.comment(
            carla(),
            T4Fixture.CARD,
            "<p>t4-secret-lien externe <a href=\"https://exemple.test/doc.pdf\">doc</a></p>"),
        201);
    assertThat(StorageInspectionStub.calls()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-001 / SC-BOARD-026 — le contenu du commentaire n'apparaît dans aucune ligne INFO")
  void contentNeverLoggedAtInfo(CapturedOutput output) {
    assertStatus(t4.comment(carla(), T4Fixture.CARD, "<p>t4-secret-journal @Dan Martin</p>"), 201);
    assertStatus(t4.comment(carla(), T4Fixture.CARD, ""), 400);
    for (String line : output.getAll().split("\n")) {
      if (line.contains(" INFO ") || line.contains("\"level\":\"INFO\"")) {
        assertThat(line).as("ligne INFO").doesNotContain(T4Fixture.SECRET_MARK);
      }
    }
  }
}
