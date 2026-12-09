package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-041 — lecture croisée de T1 : une pièce téléversée par Symfony est lue par
 * attachment-service (octets identiques à ceux du téléversement), renommée par Symfony elle est
 * servie sous son nouveau nom (aucun cache), supprimée par Symfony elle devient « Ressource
 * introuvable. » (404) sur {@code /content}.
 */
@Tag("compat")
class CrossWritersReadCompatTest {
  static T1MirrorSeed seed;

  @BeforeAll
  static void seed() {
    seed = T1MirrorSeed.seed();
  }

  @Test
  @DisplayName("SC-ATTACH-041 — /content d'attachment-service rend les octets que Symfony a reçus")
  void bytesRoundTrip() throws Exception {
    byte[] original = java.nio.file.Files.readAllBytes(PhpOracle.corpus("png.png"));
    Response r =
        as(ATTACHMENT, seed.alice)
            .header("Host", T1MirrorSeed.HOST)
            .get("/api/attachments/" + seed.png.id() + "/content");
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.asByteArray()).isEqualTo(original);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — renommage par Symfony : le nom servi par /uploads change sans redémarrage")
  void renameIsVisible() {
    Response rename =
        as(SYMFONY, seed.alice)
            .contentType("application/json")
            .body("{\"name\":\"renomme.pdf\"}")
            .patch("/api/attachments/" + seed.pdf.id());
    assertThat(rename.statusCode()).isEqualTo(200);
    Response r =
        as(ATTACHMENT, null).header("Host", T1MirrorSeed.HOST).get("/uploads/" + seed.pdf.key());
    String where = r.getHeader("Content-Disposition") + " " + r.getHeader("Location");
    assertThat(where).contains("renomme.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — suppression par Symfony : /content répond 404 « Ressource introuvable. »")
  void deleteIsVisible() {
    Response delete = as(SYMFONY, seed.alice).delete("/api/attachments/" + seed.csv.id());
    assertThat(delete.statusCode()).isIn(200, 204);
    Response r =
        as(ATTACHMENT, seed.alice)
            .header("Host", T1MirrorSeed.HOST)
            .get("/api/attachments/" + seed.csv.id() + "/content");
    assertThat(r.statusCode()).isEqualTo(404);
    assertThat(r.asString()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
  }
}
