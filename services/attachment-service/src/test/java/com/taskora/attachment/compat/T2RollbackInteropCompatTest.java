package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.DRIVER;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T2Images;
import io.restassured.response.Response;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-051 (critique) — retour arrière de T2 : les données créées par attachment-service sont
 * lisibles et gérables par Symfony, et inversement. Une même carte (créée par Symfony) sert aux
 * deux amonts : attachment-service téléverse (pièce jointe, miniature, fichier du texte riche),
 * Symfony liste, diffuse ({@code /uploads}), renomme et supprime ; puis l'inverse. Mêmes clés
 * (motif), mêmes options d'objet, fichiers locaux lisibles (0644, dossiers 0755), miniatures WebP
 * affichables, objets supprimés par l'un plus servis par l'autre. Exécuté par Manuel (tag {@code
 * compat}), passes {@code s3} puis {@code local}.
 */
@Tag("compat")
class T2RollbackInteropCompatTest {
  private static Account alice;
  private static int card;

  @BeforeAll
  static void setUp() {
    alice = AttachmentCompatStack.register("Alice Retour T2");
    card = AttachmentCompatStack.card(alice);
  }

  private static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  private static JsonNode upload(String base, String name, String mime, byte[] bytes) {
    Response r =
        as(base, alice)
            .header("Host", T1MirrorSeed.HOST)
            .multiPart("file", name, bytes, mime)
            .post("/api/cards/" + card + "/attachments");
    assertThat(r.statusCode()).as("%s : %s", base, r.asString()).isEqualTo(201);
    return AttachmentCompatStack.json(r);
  }

  private static JsonNode list(String base) {
    Response r =
        as(base, alice)
            .header("Host", T1MirrorSeed.HOST)
            .get("/api/cards/" + card + "/attachments");
    assertThat(r.statusCode()).isEqualTo(200);
    return AttachmentCompatStack.json(r);
  }

  private static boolean listed(String base, long id) {
    for (JsonNode n : list(base)) {
      if (n.get("id").asLong() == id) {
        return true;
      }
    }
    return false;
  }

  /**
   * {@code GET /uploads/<clé>} : type servi (en-tête en local, paramètre de l'URL présignée en S3).
   */
  private static String servedType(String base, String url) {
    String prefix = "local".equals(DRIVER) && SYMFONY.equals(base) ? "/index.php" : "";
    Response r = as(base, null).header("Host", T1MirrorSeed.HOST).get(prefix + url);
    if ("local".equals(DRIVER)) {
      assertThat(r.statusCode()).as("%s %s", base, url).isEqualTo(200);
      return r.getHeader("Content-Type");
    }
    assertThat(r.statusCode()).as("%s %s", base, url).isEqualTo(302);
    for (String pair : URI.create(r.getHeader("Location")).getRawQuery().split("&")) {
      int eq = pair.indexOf('=');
      if ("response-content-type".equals(pair.substring(0, eq))) {
        return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      }
    }
    throw new AssertionError("redirection sans response-content-type");
  }

  private static Map<String, String> s3Options(String url) {
    String endpoint = CompatTarget.require("compat.s3.endpoint");
    var builder =
        S3Client.builder()
            .region(Region.of(System.getProperty("compat.s3.region", "eu-west-3")))
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(
                        AttachmentCompatStack.secret("AWS_ACCESS_KEY_ID"),
                        AttachmentCompatStack.secret("AWS_SECRET_ACCESS_KEY"))));
    if (endpoint != null && !endpoint.isBlank()) {
      builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
    }
    String key = System.getProperty("compat.s3.prefix", "") + T2Compat.key(url).value();
    try (S3Client s3 = builder.build()) {
      HeadObjectResponse h =
          s3.headObject(b -> b.bucket(System.getProperty("compat.s3.bucket")).key(key));
      Map<String, String> o = new LinkedHashMap<>();
      o.put("Content-Type", h.contentType());
      o.put("Cache-Control", h.cacheControl());
      o.put("SSE", h.serverSideEncryptionAsString());
      return o;
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — créé par attachment-service, géré par Symfony : listé, diffusé (/uploads, miniature WebP comprise),"
          + " renommé puis supprimé ; les objets supprimés ne sont plus servis")
  void createdByAttachmentManagedBySymfony() throws IOException {
    JsonNode image =
        upload(ATTACHMENT, "Retour été.png", "image/png", T2Images.noisePng(1000, 800));
    JsonNode pdf = upload(ATTACHMENT, "retour.pdf", "application/pdf", corpus("pdf-minimal.pdf"));
    assertThat(image.get("thumbUrl").isNull()).as("miniature créée").isFalse();
    assertThat(listed(SYMFONY, image.get("id").asLong())).isTrue();
    assertThat(listed(SYMFONY, pdf.get("id").asLong())).isTrue();
    assertThat(servedType(SYMFONY, image.get("url").asString())).startsWith("image/png");
    assertThat(servedType(SYMFONY, image.get("thumbUrl").asString())).startsWith("image/webp");
    assertThat(servedType(SYMFONY, pdf.get("url").asString())).startsWith("application/pdf");
    ImageDimensions d = T2Compat.dimensions(image.get("thumbUrl").asString()).orElseThrow();
    assertThat(new int[] {d.width(), d.height()}).containsExactly(640, 512);

    Response renamed =
        as(SYMFONY, alice)
            .header("Host", T1MirrorSeed.HOST)
            .contentType("application/json")
            .body("{\"name\":\"renomme-par-symfony\"}")
            .patch("/api/attachments/" + pdf.get("id").asLong());
    assertThat(renamed.statusCode()).isEqualTo(200);
    assertThat(AttachmentCompatStack.json(renamed).get("name").asString())
        .isEqualTo("renomme-par-symfony.pdf");
    Response sym =
        as(SYMFONY, alice)
            .header("Host", T1MirrorSeed.HOST)
            .delete("/api/attachments/" + image.get("id").asLong());
    assertThat(sym.statusCode()).isEqualTo(204);
    assertThat(listed(ATTACHMENT, image.get("id").asLong())).isFalse();
    assertThat(T2Compat.storage().exists(T2Compat.key(image.get("url").asString()))).isFalse();
    assertThat(T2Compat.storage().exists(T2Compat.key(image.get("thumbUrl").asString()))).isFalse();
    Response gone =
        as(ATTACHMENT, alice)
            .header("Host", T1MirrorSeed.HOST)
            .get("/api/attachments/" + image.get("id").asLong() + "/content");
    assertThat(gone.statusCode()).isEqualTo(404);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — créé par Symfony, géré par attachment-service : listé, renommé, supprimé ; objets supprimés plus servis")
  void createdBySymfonyManagedByAttachment() throws IOException {
    JsonNode image = upload(SYMFONY, "Aller été.png", "image/png", T2Images.noisePng(1000, 800));
    assertThat(listed(ATTACHMENT, image.get("id").asLong())).isTrue();
    Response renamed =
        as(ATTACHMENT, alice)
            .header("Host", T1MirrorSeed.HOST)
            .contentType("application/json")
            .body("{\"name\":\"renomme-par-attachment\"}")
            .patch("/api/attachments/" + image.get("id").asLong());
    assertThat(renamed.statusCode()).isEqualTo(200);
    assertThat(listed(SYMFONY, image.get("id").asLong())).isTrue();
    Response deleted =
        as(ATTACHMENT, alice)
            .header("Host", T1MirrorSeed.HOST)
            .delete("/api/attachments/" + image.get("id").asLong());
    assertThat(deleted.statusCode()).isEqualTo(204);
    assertThat(listed(SYMFONY, image.get("id").asLong())).isFalse();
    assertThat(T2Compat.storage().exists(T2Compat.key(image.get("url").asString()))).isFalse();
    if (!image.get("thumbUrl").isNull()) {
      assertThat(T2Compat.storage().exists(T2Compat.key(image.get("thumbUrl").asString())))
          .isFalse();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — mêmes options d'objet (type, Cache-Control immuable, chiffrement AES256) pour un original, une miniature et"
          + " un fichier de texte riche écrits par chacun des deux services (S3)")
  void sameObjectOptions() {
    if (!"s3".equals(DRIVER)) {
      JsonNode local =
          upload(ATTACHMENT, "options.pdf", "application/pdf", corpus("pdf-minimal.pdf"));
      assertThat(local.get("url").asString())
          .matches("^/uploads/\\d{4}/\\d{2}/[0-9a-f]{32}/options\\.pdf$");
      return;
    }
    JsonNode sf = upload(SYMFONY, "options.pdf", "application/pdf", corpus("pdf-minimal.pdf"));
    JsonNode at = upload(ATTACHMENT, "options.pdf", "application/pdf", corpus("pdf-minimal.pdf"));
    assertThat(s3Options(at.get("url").asString())).isEqualTo(s3Options(sf.get("url").asString()));
    Response richS =
        as(SYMFONY, alice)
            .multiPart("file", "texte.pdf", corpus("pdf-minimal.pdf"), "application/pdf")
            .post("/api/uploads");
    Response richA =
        as(ATTACHMENT, alice)
            .multiPart("file", "texte.pdf", corpus("pdf-minimal.pdf"), "application/pdf")
            .post("/api/uploads");
    assertThat(richA.statusCode()).isEqualTo(richS.statusCode()).isEqualTo(201);
    assertThat(s3Options(AttachmentCompatStack.json(richA).get("url").asString()))
        .isEqualTo(s3Options(AttachmentCompatStack.json(richS).get("url").asString()));
    JsonNode imageS = upload(SYMFONY, "vignette.png", "image/png", T2Images.noisePng(1000, 800));
    JsonNode imageA = upload(ATTACHMENT, "vignette.png", "image/png", T2Images.noisePng(1000, 800));
    assertThat(s3Options(imageA.get("thumbUrl").asString()))
        .isEqualTo(s3Options(imageS.get("thumbUrl").asString()));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-051 — pilote local : fichiers et dossiers écrits par attachment-service avec les mêmes droits que ceux de Symfony"
          + " (0644 et 0755, lisibles par api), miniature comprise")
  void localPermissionsMatchSymfony() throws IOException {
    if (!"local".equals(DRIVER)) {
      assertThat(DRIVER).isEqualTo("s3");
      return;
    }
    Path root = Path.of(CompatTarget.require("compat.local.dir"));
    JsonNode sf = upload(SYMFONY, "droits.png", "image/png", T2Images.noisePng(1000, 800));
    JsonNode at = upload(ATTACHMENT, "droits.png", "image/png", T2Images.noisePng(1000, 800));
    for (String field : new String[] {"url", "thumbUrl"}) {
      Path fileS = root.resolve(T2Compat.key(sf.get(field).asString()).value());
      Path fileA = root.resolve(T2Compat.key(at.get(field).asString()).value());
      Set<PosixFilePermission> expected = Files.getPosixFilePermissions(fileS);
      assertThat(Files.getPosixFilePermissions(fileA)).as(field + " : fichier").isEqualTo(expected);
      assertThat(Files.getPosixFilePermissions(fileA.getParent()))
          .as(field + " : dossier de l'objet")
          .isEqualTo(Files.getPosixFilePermissions(fileS.getParent()));
    }
  }
}
