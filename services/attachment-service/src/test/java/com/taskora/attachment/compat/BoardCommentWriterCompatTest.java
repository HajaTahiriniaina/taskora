package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.JSON;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static com.taskora.attachment.compat.AttachmentCompatStack.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-038 — pièce jointe de commentaire <b>écrite par board-service</b> (T4 de board) et lue
 * par attachment-service sans redémarrage (réserve R4 de la recette T1). Le fichier est téléversé
 * par Symfony ({@code POST /api/uploads}), le commentaire qui le cite est posté sur board-service.
 *
 * <p>Prérequis de la pile : {@code BOARD_GRANT_COMMENT_FILES=on} (droit INSERT de board sur {@code
 * taskora.attachment}), sinon board répond 503.
 */
@Tag("compat")
class BoardCommentWriterCompatTest {
  private static final String BOARD =
      System.getProperty("compat.board.url", "http://localhost:8083");
  private static final String NAME = "att-compat-board-note.pdf";

  private static Account alice;
  private static int card;

  /** Commentaire de board et la pièce jointe qu'il a créée. */
  private record Posted(int comment, int attachment, String key, byte[] bytes) {}

  @BeforeAll
  static void seed() {
    alice = AttachmentCompatStack.register("att-compat-board");
    card = AttachmentCompatStack.card(alice);
  }

  private static Posted post() {
    byte[] bytes =
        ("%PDF-1.4\n% att-compat commentaire " + java.util.UUID.randomUUID() + "\n")
            .getBytes(StandardCharsets.UTF_8);
    Response uploaded =
        as(SYMFONY, alice).multiPart("file", NAME, bytes, "application/pdf").post("/api/uploads");
    assertThat(uploaded.statusCode()).as("téléversement : %s", uploaded.asString()).isEqualTo(201);
    String url = json(uploaded).get("url").asString();
    String content = "<p><a href=\"" + url + "\">📎 " + NAME + "</a></p>";
    Response comment =
        as(BOARD, alice)
            .contentType("application/json")
            .body("{\"content\":" + JSON.writeValueAsString(content) + "}")
            .post("/api/cards/" + card + "/comments");
    assertThat(comment.statusCode())
        .as(
            "commentaire sur board-service (503 = BOARD_GRANT_COMMENT_FILES absent de la pile) : %s",
            comment.asString())
        .isEqualTo(201);
    JsonNode body = json(comment);
    JsonNode attachments = body.get("attachments");
    assertThat(attachments.size()).as("pièce jointe créée par board").isEqualTo(1);
    assertThat(attachments.get(0).get("name").asString()).isEqualTo(NAME);
    return new Posted(
        body.get("id").asInt(),
        attachments.get(0).get("id").asInt(),
        url.substring("/uploads/".length()),
        bytes);
  }

  private static Response content(int attachment) {
    return as(ATTACHMENT, alice)
        .header("Host", T1MirrorSeed.HOST)
        .get("/api/attachments/" + attachment + "/content");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-038 — commentaire écrit par board-service : /content 200 octets égaux, /uploads sous"
          + " le nom de la ligne, sans redémarrage")
  void boardRowIsRead() {
    Posted posted = post();
    Response r = content(posted.attachment());
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.asByteArray()).isEqualTo(posted.bytes());
    assertThat(ServedUploads.disposition(ATTACHMENT, posted.key()))
        .isEqualTo("inline; filename=" + NAME);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-038 — pièce de commentaire de board renommée par Symfony : nouveau nom servi par"
          + " /uploads")
  void renameBySymfonyIsVisible() {
    Posted posted = post();
    assertThat(ServedUploads.disposition(ATTACHMENT, posted.key()))
        .isEqualTo("inline; filename=" + NAME);
    Response rename =
        as(SYMFONY, alice)
            .contentType("application/json")
            .body("{\"name\":\"att-compat-board-renomme.pdf\"}")
            .patch("/api/attachments/" + posted.attachment());
    assertThat(rename.statusCode()).as(rename.asString()).isEqualTo(200);
    assertThat(ServedUploads.disposition(ATTACHMENT, posted.key()))
        .isEqualTo("inline; filename=att-compat-board-renomme.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-038 — commentaire supprimé par board-service : /content répond 404 « Ressource"
          + " introuvable. »")
  void commentDeletedByBoard() {
    Posted posted = post();
    assertThat(content(posted.attachment()).statusCode()).isEqualTo(200);
    Response delete = as(BOARD, alice).delete("/api/comments/" + posted.comment());
    assertThat(delete.statusCode()).as(delete.asString()).isEqualTo(204);
    Response r = content(posted.attachment());
    assertThat(r.statusCode()).isEqualTo(404);
    assertThat(r.asString()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
  }
}
