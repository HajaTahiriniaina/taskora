package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.DRIVER;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-059 (critique) — interopérabilité des aperçus au retour arrière : un aperçu créé d'un
 * côté est renvoyé tel quel par l'autre, diffusé par {@code /uploads/<preview_key>} sous le nom
 * {@code <nom sans extension>.pdf} par les deux, et supprimé par le {@code DELETE} des deux.
 */
@Tag("compat")
class T3RollbackInteropCompatTest {
  private static Account alice;
  private static int card;

  @BeforeAll
  static void setUp() {
    alice = AttachmentCompatStack.register("Alice Retour T3");
    card = AttachmentCompatStack.card(alice);
  }

  /** {@code Content-Disposition} servi : en-tête en local, paramètre de l'URL présignée en S3. */
  private static String servedDisposition(String base, String url) {
    String prefix = "local".equals(DRIVER) && SYMFONY.equals(base) ? "/index.php" : "";
    Response r =
        as(base, null)
            .redirects()
            .follow(false)
            .header("Host", T1MirrorSeed.HOST)
            .get(prefix + url);
    if ("local".equals(DRIVER)) {
      assertThat(r.statusCode()).as("%s %s", base, url).isEqualTo(200);
      return r.getHeader("Content-Disposition");
    }
    assertThat(r.statusCode()).as("%s %s", base, url).isEqualTo(302);
    for (String pair : URI.create(r.getHeader("Location")).getRawQuery().split("&")) {
      int eq = pair.indexOf('=');
      if ("response-content-disposition".equals(pair.substring(0, eq))) {
        return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      }
    }
    throw new AssertionError("redirection sans response-content-disposition");
  }

  private static void roundTrip(String creator, String other, String deleter) {
    long id =
        T3Compat.upload(creator, alice, card, "retour.docx", T3Compat.corpus("document.docx"));
    String url = T3Compat.url(T3Compat.preview(creator, alice, id));
    assertThat(T3Compat.url(T3Compat.preview(other, alice, id))).isEqualTo(url);
    assertThat(servedDisposition(SYMFONY, url)).contains("retour.pdf");
    assertThat(servedDisposition(ATTACHMENT, url)).contains("retour.pdf");
    assertThat(T2Compat.storage().exists(T2Compat.key(url))).isTrue();
    Response deleted =
        as(deleter, alice).header("Host", T1MirrorSeed.HOST).delete("/api/attachments/" + id);
    assertThat(deleted.statusCode()).isEqualTo(204);
    assertThat(T2Compat.storage().exists(T2Compat.key(url))).isFalse();
  }

  @Test
  @DisplayName("SC-ATTACH-059 aperçu créé par attachment-service, relu puis supprimé par Symfony")
  void createdByAttachmentDeletedBySymfony() {
    roundTrip(ATTACHMENT, SYMFONY, SYMFONY);
  }

  @Test
  @DisplayName("SC-ATTACH-059 aperçu créé par Symfony, relu puis supprimé par attachment-service")
  void createdBySymfonyDeletedByAttachment() {
    roundTrip(SYMFONY, ATTACHMENT, ATTACHMENT);
  }
}
