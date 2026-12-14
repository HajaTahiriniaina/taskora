package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static com.taskora.attachment.compat.AttachmentCompatStack.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-038 — pièce jointe écrite comme le transfert Trello ({@code
 * TrelloFileTransfer::attach}) et lue par attachment-service (réserve R4 de la recette T1). Aucun
 * appel à Trello : l'objet est téléversé par {@code POST /api/uploads}, la ligne est insérée en SQL
 * par la console Symfony ({@code docker compose exec api}) avec les particularités du transfert :
 * auteur repris du fichier importé ({@code $file->getUploader()}, nul si le membre Trello n'est
 * associé à aucun compte : c'est le cas écrit ici), date d'origine d'un autre mois que la clé, nom
 * tel que venu de Trello, sans miniature (fichier non image).
 */
@Tag("compat")
class TrelloTransferWriterCompatTest {
  private static final String PROJECT =
      System.getProperty("compat.compose.project", "taskora-att-t0-compat");
  private static final String NAME = "att-compat-Relevé trello.pdf";
  private static final String MIME = "application/pdf";

  private static Account alice;
  private static int card;

  /** Ligne transférée. */
  private record Transferred(int id, String key, byte[] bytes) {}

  @BeforeAll
  static void seed() {
    alice = AttachmentCompatStack.register("att-compat-trello");
    card = AttachmentCompatStack.card(alice);
  }

  /** Littéral SQL sûr et indépendant de l'encodage de la ligne de commande. */
  private static String utf8(String value) {
    return "CONVERT(X'"
        + HexFormat.of().formatHex(value.getBytes(StandardCharsets.UTF_8))
        + "' USING utf8mb4)";
  }

  private static void runSql(String sql) throws IOException, InterruptedException {
    Process p =
        new ProcessBuilder(
                "docker",
                "compose",
                "-p",
                PROJECT,
                "exec",
                "-T",
                "api",
                "php",
                "bin/console",
                "dbal:run-sql",
                sql)
            .redirectErrorStream(true)
            .start();
    String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(Duration.ofMinutes(1))).as("dbal:run-sql terminé").isTrue();
    assertThat(p.exitValue()).as("dbal:run-sql : %s", output).isZero();
  }

  private static Transferred transfer(String name) throws IOException, InterruptedException {
    byte[] bytes =
        ("%PDF-1.4\n% att-compat trello " + UUID.randomUUID() + "\n")
            .getBytes(StandardCharsets.UTF_8);
    Response uploaded =
        as(SYMFONY, alice)
            .multiPart("file", "att-compat-trello.pdf", bytes, MIME)
            .post("/api/uploads");
    assertThat(uploaded.statusCode()).as("téléversement : %s", uploaded.asString()).isEqualTo(201);
    String url = json(uploaded).get("url").asString();
    String key = url.substring("/uploads/".length());
    assertThat(key).matches("[0-9]{4}/[0-9]{2}/[A-Za-z0-9._/-]+").doesNotStartWith("2019/03/");

    runSql(
        "INSERT INTO attachment (name, storage_key, mime_type, size, created_at, card_id,"
            + " uploader_id, comment_id, thumb_key, preview_key) VALUES ("
            + utf8(name)
            + ", '"
            + key
            + "', '"
            + MIME
            + "', "
            + bytes.length
            + ", '2019-03-15 10:00:00', "
            + card
            + ", NULL, NULL, NULL, NULL)");

    Response list = as(SYMFONY, alice).get("/api/cards/" + card + "/attachments");
    assertThat(list.statusCode()).as(list.asString()).isEqualTo(200);
    for (JsonNode row : json(list)) {
      if (url.equals(row.get("url").asString())) {
        assertThat(row.get("name").asString()).isEqualTo(name);
        assertThat(row.get("createdAt").asString()).startsWith("2019-03-15");
        return new Transferred(row.get("id").asInt(), key, bytes);
      }
    }
    throw new AssertionError("ligne insérée absente de la liste de la carte");
  }

  /** Supprime la ligne et l'objet (Alice est propriétaire du tableau). */
  private static void delete(Transferred t) {
    Response r = as(SYMFONY, alice).delete("/api/attachments/" + t.id());
    assertThat(r.statusCode()).as("nettoyage : %s", r.asString()).isIn(200, 204);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-038 — ligne écrite comme le transfert Trello (sans auteur, date d'un autre mois que"
          + " la clé) : /content 200 octets égaux, /uploads sous le nom de la ligne comme Symfony")
  void transferredRowIsRead() throws Exception {
    Transferred t = transfer(NAME);
    try {
      Response r =
          as(ATTACHMENT, alice)
              .header("Host", T1MirrorSeed.HOST)
              .get("/api/attachments/" + t.id() + "/content");
      assertThat(r.statusCode()).isEqualTo(200);
      assertThat(r.getHeader("Content-Length")).isEqualTo(String.valueOf(t.bytes().length));
      assertThat(r.asByteArray()).isEqualTo(t.bytes());
      assertThat(ServedUploads.disposition(ATTACHMENT, t.key()))
          .startsWith("inline; ")
          .contains("filename*=utf-8''att-compat-Relev%C3%A9%20trello.pdf")
          .isEqualTo(ServedUploads.disposition(SYMFONY, t.key()));
    } finally {
      delete(t);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-038 — nom venu de Trello contenant « / » : /uploads répond 500 (GET et HEAD)")
  void slashInTransferredName() throws Exception {
    Transferred t = transfer("att-compat-a/b.pdf");
    try {
      for (String method : List.of("GET", "HEAD")) {
        Response r =
            as(ATTACHMENT, null)
                .header("Host", T1MirrorSeed.HOST)
                .request(method, "/uploads/" + t.key());
        assertThat(r.statusCode()).as(method).isEqualTo(500);
      }
    } finally {
      delete(t);
    }
  }
}
