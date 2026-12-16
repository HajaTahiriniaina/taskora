package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Part;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-001, 002, 003 — {@code POST /api/cards/{id}/attachments} commun aux deux pilotes
 * (objet, ligne, activité, outbox, réponse). Les classes concrètes ({@code UploadCardAttachmentIT},
 * {@code UploadCardAttachmentS3IT}) fournissent le stockage.
 */
abstract class UploadCardAttachmentContract extends T2WebTestBase {
  protected static final byte[] PDF = read("pdf-minimal.pdf");

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  private static byte[] read(String corpus) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(corpus));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-001 — ajout d'un PDF par Alice : 201, nom, type détecté, url AAAA/MM/<32 hex>/Rapport-final.pdf,"
          + " auteur, date ATOM de Paris, objet identique, ligne, activité et événement HELD")
  void nominal() {
    long before = T2Data.attachmentCount();
    LocalDateTime start = LocalDateTime.now(PARIS);
    Resp r =
        postFile(T2Data.ALICE, T2Data.CARD, "Rapport final.pdf", "application/octet-stream", PDF);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    JsonNode b = r.json();
    assertThat(b.get("name").asString()).isEqualTo("Rapport final.pdf");
    assertThat(b.get("mime").asString())
        .as("type détecté, pas celui du client")
        .isEqualTo("application/pdf");
    assertThat(b.get("ext").asString()).isEqualTo("pdf");
    assertThat(b.get("image").asBoolean()).isFalse();
    assertThat(b.get("thumbUrl").isNull()).isTrue();
    assertThat(b.get("size").asLong()).isEqualTo(PDF.length);
    assertThat(b.get("commentId").isNull()).isTrue();
    assertThat(b.get("url").asString())
        .matches("^/uploads/\\d{4}/\\d{2}/[0-9a-f]{32}/Rapport-final\\.pdf$");
    assertThat(b.get("uploader").get("id").asInt()).isEqualTo(T2Data.ALICE);
    assertThat(b.get("uploader").get("name").asString()).isEqualTo("Alice");
    String key = assertStoredAs(b, "Rapport final.pdf");

    ZonedDateTime created = ZonedDateTime.parse(b.get("createdAt").asString());
    assertThat(b.get("createdAt").asString())
        .matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\+0[12]:00$");
    assertThat(created.toLocalDateTime())
        .isBetween(start.minusSeconds(2), LocalDateTime.now(PARIS).plusSeconds(2));
    assertThat(created.getOffset())
        .isEqualTo(PARIS.getRules().getOffset(created.toLocalDateTime()));

    assertThat(storage().exists(key)).isTrue();
    assertThat(storage().read(key)).isEqualTo(PDF);
    if ("s3".equals(storage().driver())) {
      T2Storage.S3Options o = storage().s3Options(key);
      assertThat(o.contentType()).isEqualTo("application/pdf");
      assertThat(o.cacheControl()).isEqualTo("public, max-age=31536000, immutable");
      assertThat(o.serverSideEncryption()).isEqualTo("AES256");
    }

    Map<String, Object> row = T2Data.row(b.get("id").asLong());
    assertThat(row.get("storage_key")).isEqualTo(key);
    assertThat(row.get("card_id")).isEqualTo(T2Data.CARD);
    assertThat(row.get("uploader_id")).isEqualTo(T2Data.ALICE);
    assertThat(row.get("mime_type")).isEqualTo("application/pdf");
    assertThat(((Number) row.get("size")).longValue()).isEqualTo(PDF.length);
    assertThat(row.get("comment_id")).isNull();
    assertThat(row.get("thumb_key")).isNull();
    assertThat(T2Data.attachmentCount()).isEqualTo(before + 1);
    assertThat(r.text()).isEqualTo(T2Data.expectedJson(b.get("id").asLong()));

    List<Map<String, Object>> acts = T2Data.activities(T2Data.CARD);
    Map<String, Object> last = acts.getLast();
    assertThat(last.get("type")).isEqualTo("attachment");
    assertThat(last.get("data")).isEqualTo("{\"name\":\"Rapport final.pdf\"}");
    assertThat(last.get("actor_id")).isEqualTo(T2Data.ALICE);
    assertThat(last.get("external_actor")).isNull();
    assertThat(last.get("created_at")).isEqualTo(row.get("created_at"));
    assertThat(T2Data.outbox())
        .anySatisfy(e -> assertThat(e.get("type")).isEqualTo("AttachmentAdded"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-001 — le type du client n'est jamais retenu : un PDF annoncé image/png reste un PDF")
  void detectedTypeWins() {
    Resp r = postFile(T2Data.ALICE, T2Data.CARD, "annonce.pdf", "image/png", PDF);
    assertThat(r.status()).isEqualTo(201);
    assertThat(r.json().get("mime").asString()).isEqualTo("application/pdf");
    assertThat(r.json().get("image").asBoolean()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-001 — carte archivée : accès normal (201) ; membre simple (Carla) : 201 avec Carla pour auteur")
  void archivedAndMember() {
    Resp archived = postFile(T2Data.ALICE, T2Data.CARD_ARCHIVED, "a.pdf", "application/pdf", PDF);
    assertThat(archived.status()).isEqualTo(201);
    Resp carla = postFile(T2Data.CARLA, T2Data.CARD, "c.pdf", "application/pdf", PDF);
    assertThat(carla.status()).isEqualTo(201);
    assertThat(carla.json().get("uploader").get("id").asInt()).isEqualTo(T2Data.CARLA);
    assertThat(T2Data.row(carla.json().get("id").asLong()).get("uploader_id"))
        .isEqualTo(T2Data.CARLA);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-001 — deux envois du même fichier : deux clés distinctes (aléa de 32 hex), deux lignes")
  void twoUploadsTwoKeys() {
    Resp a = postFile(T2Data.ALICE, T2Data.CARD, "meme.pdf", "application/pdf", PDF);
    Resp b = postFile(T2Data.ALICE, T2Data.CARD, "meme.pdf", "application/pdf", PDF);
    assertThat(a.status()).isEqualTo(201);
    assertThat(b.status()).isEqualTo(201);
    assertThat(a.json().get("url").asString()).isNotEqualTo(b.json().get("url").asString());
    assertThat(a.json().get("id").asLong()).isNotEqualTo(b.json().get("id").asLong());
  }

  @Test
  @DisplayName("SC-ATTACH-002 — fichier vide (0 octet) : 201, size 0, image false")
  void emptyFile() {
    Resp r =
        postFile(T2Data.ALICE, T2Data.CARD, "vide.bin", "application/octet-stream", new byte[0]);
    assertThat(r.status()).isEqualTo(201);
    assertThat(r.json().get("size").asLong()).isZero();
    assertThat(r.json().get("image").asBoolean()).isFalse();
    String key = keyOf(r.json().get("url").asString());
    assertThat(storage().read(key)).isEmpty();
  }

  /** Refus du corps : 400, aucun objet, aucune ligne, aucune activité, aucune miniature. */
  private void assertRefused(Resp r) {
    assertThat(r.status()).isEqualTo(400);
    assertThat(r.text()).isEqualTo(MISSING_FILE);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-002 — « file » absent, champ texte au lieu d'un fichier, filename vide, corps non multipart"
          + " ou absent : 400 « Fichier manquant ou trop volumineux (100 Mo max). », rien d'écrit")
  void missingFile() {
    Set<String> keys = storage().keys();
    long rows = T2Data.attachmentCount();
    long acts = T2Data.activityCount();
    String token = T2Data.token(T2Data.ALICE);
    String target = attachmentsOf(T2Data.CARD);
    assertRefused(T2Http.multipart(port, target, token, List.of(Part.text("autre", "x"))));
    assertRefused(
        T2Http.multipart(port, target, token, List.of(Part.text("file", "pas un fichier"))));
    assertRefused(
        T2Http.multipart(
            port, target, token, List.of(Part.file("file", "", "application/pdf", PDF))));
    assertRefused(
        T2Http.body(port, "POST", target, token, "application/json", "{\"file\":1}".getBytes()));
    assertRefused(T2Http.body(port, "POST", target, token, null, new byte[0]));
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(T2Data.activityCount()).isEqualTo(acts);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-003 — HTML nommé photo.png : clé .bin et image false ; SVG logo.svg : clé .svg, image false")
  void disguisedHtmlAndSvg() throws IOException {
    Resp html = postFile(T2Data.ALICE, T2Data.CARD, "photo.png", "image/png", read("page.html"));
    assertThat(html.status()).isEqualTo(201);
    assertThat(html.json().get("image").asBoolean()).isFalse();
    String key = assertStoredAs(html.json(), "photo.png");
    assertThat(key).endsWith("/photo.bin");
    assertThat(html.json().get("name").asString()).isEqualTo("photo.png");

    Resp svg = postFile(T2Data.ALICE, T2Data.CARD, "logo.svg", "image/svg+xml", read("image.svg"));
    assertThat(svg.status()).isEqualTo(201);
    assertThat(svg.json().get("image").asBoolean()).isFalse();
    assertThat(assertStoredAs(svg.json(), "logo.svg")).endsWith("/logo.svg");
    assertThat(Files.size(PhpOracle.corpus("image.svg")))
        .isEqualTo(svg.json().get("size").asLong());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-003 — vrai JPEG nommé image.jpeg.exe : clé .jpg et image true ; vrai PDF : .pdf")
  void realJpegAndPdf() {
    Resp jpeg =
        postFile(
            T2Data.ALICE,
            T2Data.CARD,
            "image.jpeg.exe",
            "application/octet-stream",
            read("jpeg-sans-exif.jpg"));
    assertThat(jpeg.status()).isEqualTo(201);
    assertThat(jpeg.json().get("image").asBoolean()).isTrue();
    assertThat(jpeg.json().get("mime").asString()).isEqualTo("image/jpeg");
    assertThat(assertStoredAs(jpeg.json(), "image.jpeg.exe")).endsWith(".jpg");
    Resp pdf = postFile(T2Data.ALICE, T2Data.CARD, "contrat.pdf", "application/pdf", PDF);
    assertThat(assertStoredAs(pdf.json(), "contrat.pdf")).endsWith("/contrat.pdf");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-003 — PNG tronqué dans l'en-tête, nommé .png : pas d'image pour getimagesize (/api/uploads :"
          + " image false), clé .png et type image/png (oracle), aucune miniature ; pièce jointe : image d'après la clé")
  void truncatedPngIsNotAnImage() {
    JsonNode oracle =
        PhpOracle.results("t0-store-local.json").stream()
            .filter(o ->
                o.has("file")
                    && "png-tronque-dans-ihdr.png".equals(o.get("file").asString())
                    && "casse.png".equals(o.get("input").asString()))
            .findFirst()
            .orElseThrow()
            .get("value");
    assertThat(oracle.get("keyTail").asString()).isEqualTo("casse.png");
    assertThat(oracle.get("mime").asString()).isEqualTo("image/png");
    assertThat(oracle.get("image").asBoolean()).isFalse();
    byte[] bytes = read("png-tronque-dans-ihdr.png");

    Resp upload = postUpload(T2Data.ALICE, "casse.png", "image/png", bytes);
    assertThat(upload.status()).as(upload.text()).isEqualTo(201);
    assertThat(upload.json().get("image").asBoolean())
        .as("en-tête invalide : pas d'image pour getimagesize")
        .isFalse();
    assertThat(upload.json().get("mime").asString()).isEqualTo(oracle.get("mime").asString());
    assertThat(assertStoredAs(upload.json(), "casse.png"))
        .endsWith("/" + oracle.get("keyTail").asString());

    Set<String> before = storage().keys();
    Resp r = postFile(T2Data.ALICE, T2Data.CARD, "casse.png", "image/png", bytes);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    String key = keyOf(r.json().get("url").asString());
    assertThat(key).matches("^\\d{4}/\\d{2}/[0-9a-f]{32}/casse\\.png$");
    assertThat(r.json().get("name").asString()).isEqualTo(oracle.get("name").asString());
    assertThat(r.json().get("mime").asString()).isEqualTo(oracle.get("mime").asString());
    assertThat(r.json().get("image").asBoolean())
        .as("Presenter : image d'après l'extension de la clé")
        .isTrue();
    assertThat(r.json().get("thumbUrl").isNull()).isTrue();
    long id = r.json().get("id").asLong();
    assertThat(T2Data.row(id).get("storage_key")).isEqualTo(key);
    assertThat(T2Data.row(id).get("thumb_key")).isNull();
    assertThat(r.text()).isEqualTo(T2Data.expectedJson(id));
    assertThat(storage().read(key)).isEqualTo(bytes);
    Set<String> added = new java.util.HashSet<>(storage().keys());
    added.removeAll(before);
    assertThat(added).as("l'original seul, aucune miniature").containsExactly(key);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-001 — aucune requête d'écriture avant l'accès : un refus d'accès n'écrit ni objet ni ligne")
  void refusalWritesNothing() {
    Set<String> keys = storage().keys();
    long rows = T2Data.attachmentCount();
    T1Instrumentation.reset();
    Resp r = postFile(T2Data.EVE, T2Data.CARD, "x.pdf", "application/pdf", PDF);
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.text()).isEqualTo(NOT_FOUND);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(
            AttachmentDatabase.count(
                "SELECT COUNT(*) FROM taskora.activity WHERE actor_id = ?", T2Data.EVE))
        .isZero();
  }
}
