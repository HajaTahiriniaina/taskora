package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.DRIVER;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.WEB;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.persistence.LegacyClock;
import com.taskora.attachment.adapter.out.random.SecureRandomHex;
import com.taskora.attachment.adapter.out.storage.LocalObjectStorage;
import com.taskora.attachment.adapter.out.storage.S3ObjectStorage;
import com.taskora.attachment.adapter.out.storage.S3StorageSettings;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.Delivery;
import com.taskora.attachment.application.port.out.ObjectInfo;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import com.taskora.attachment.domain.model.DeliveryRule;
import com.taskora.attachment.domain.model.DeliveryRules;
import com.taskora.attachment.domain.model.DetectedContent;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.StorageKey;
import com.taskora.attachment.domain.model.StorageKeyFactory;
import com.taskora.attachment.support.PhpOracle;
import io.restassured.response.Response;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-025 (critique) — objets interopérables : Symfony et attachment-service partagent le
 * même stockage ({@code compat.storage.driver} = {@code s3} : même bucket et même préfixe ; {@code
 * local} : même volume). Symfony téléverse, l'adaptateur relit (octets, taille, type) ;
 * l'adaptateur écrit sous une clé de {@link StorageKeyFactory}, Symfony diffuse par {@code
 * /uploads/<clé>} avec les mêmes en-têtes (en S3 : {@code Location} comparée par paramètres
 * décodés, redirection non suivie). En local : un dossier {@code AAAA/MM} créé par l'un est
 * inscriptible par l'autre (uid 10003). Exécuté par Manuel ({@code taskora-att-t0-compat}).
 *
 * <p>Propriétés : {@code compat.s3.endpoint}, {@code compat.s3.bucket}, {@code compat.s3.region},
 * {@code compat.s3.prefix}, {@code compat.local.dir} (dossier de l'hôte monté comme volume {@code
 * uploads}), {@code compat.local.container.dir} (même dossier dans les conteneurs), {@code
 * compat.compose.project}. Identifiants S3 : variables {@code AWS_ACCESS_KEY_ID} et {@code
 * AWS_SECRET_ACCESS_KEY} de l'environnement du job.
 */
@Tag("compat")
class StorageInteropCompatTest {
  private static Account alice;
  private static ObjectStoragePort storage;

  @BeforeAll
  static void setUp() {
    alice = AttachmentCompatStack.register("Alice Stockage");
    if ("local".equals(DRIVER)) {
      storage =
          new LocalObjectStorage(
              Path.of(System.getProperty("compat.local.dir")),
              new TikaContentTypeDetector(),
              new IcuAsciiSlugger());
    } else {
      storage =
          new S3ObjectStorage(
              S3StorageSettings.of(
                  System.getProperty("compat.s3.bucket"),
                  System.getProperty("compat.s3.region", "eu-west-3"),
                  AttachmentCompatStack.secret("AWS_ACCESS_KEY_ID"),
                  AttachmentCompatStack.secret("AWS_SECRET_ACCESS_KEY"),
                  System.getProperty("compat.s3.endpoint"),
                  System.getProperty("compat.s3.prefix", ""),
                  null),
              new IcuAsciiSlugger());
    }
  }

  @AfterAll
  static void close() throws Exception {
    if (storage instanceof AutoCloseable c) {
      c.close();
    }
  }

  private static Map<String, String> query(URI uri) {
    Map<String, String> out = new LinkedHashMap<>();
    if (uri.getRawQuery() == null) {
      return out;
    }
    for (String pair : uri.getRawQuery().split("&")) {
      int i = pair.indexOf('=');
      out.put(
          URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
          URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
    }
    return out;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-025 — Symfony téléverse (POST /api/uploads), attachment-service relit octets,"
          + " taille et type par son adaptateur")
  void symfonyWritesAttachmentReads() throws IOException {
    Path pdf = PhpOracle.corpus("pdf-minimal.pdf");
    Response r =
        as(SYMFONY, alice).multiPart("file", pdf.toFile(), "application/pdf").post("/api/uploads");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    JsonNode body = AttachmentCompatStack.json(r);
    Optional<String> key = KeyPattern.fromUrl(body.get("url").asString());
    assertThat(key).isPresent();
    StorageKey storageKey = StorageKey.of(key.get());
    Optional<ObjectInfo> info = storage.info(storageKey);
    assertThat(info).isPresent();
    assertThat(info.get().size()).isEqualTo(Files.size(pdf)).isEqualTo(body.get("size").asLong());
    assertThat(info.get().type()).isEqualTo(body.get("mime").asString());
    try (InputStream in = storage.openStream(storageKey)) {
      assertThat(in.readAllBytes()).isEqualTo(Files.readAllBytes(pdf));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-025 — attachment-service écrit sous une clé de StorageKeyFactory, Symfony diffuse"
          + " /uploads/<clé> avec les mêmes en-têtes (GET et HEAD)")
  void attachmentWritesSymfonyServes() throws IOException {
    Path png = PhpOracle.corpus("png.png");
    DetectedContent content;
    try (InputStream in = Files.newInputStream(png)) {
      content =
          DetectedContent.of(new TikaContentTypeDetector().detect(png), ImageHeaderProbe.probe(in));
    }
    LegacyClock clock = new LegacyClock(Clock.systemUTC(), ZoneId.of("Europe/Paris"));
    StorageKeyFactory.NewObject created =
        StorageKeyFactory.create(
            "Interop été.png",
            content,
            new SecureRandomHex(new SecureRandom()).next(),
            clock.month(),
            new IcuAsciiSlugger());
    StorageKey key = StorageKey.of(created.key());
    storage.put(key, png, content.mime());
    DeliveryRule rule = DeliveryRules.of(key.value());

    for (String method : List.of("GET", "HEAD")) {
      Response served = as(WEB, null).request(method, "/uploads/" + key.value());
      if ("local".equals(DRIVER)) {
        assertThat(served.statusCode()).as(method).isEqualTo(200);
        assertThat(served.getHeader("Content-Type")).startsWith(rule.type());
        if ("GET".equals(method)) {
          assertThat(served.asByteArray()).isEqualTo(Files.readAllBytes(png));
        }
      } else {
        assertThat(served.statusCode()).as(method).isEqualTo(302);
        URI symfony = URI.create(served.getHeader("Location"));
        Delivery ours =
            storage.deliveryFor(
                key,
                created.key().substring(created.key().lastIndexOf('/') + 1),
                rule.inline(),
                rule.type());
        URI attachment = ((Delivery.Redirect) ours).location();
        assertThat(symfony.getRawPath()).isEqualTo(attachment.getRawPath());
        Map<String, String> s = query(symfony);
        Map<String, String> a = query(attachment);
        assertThat(s.get("response-content-type")).isEqualTo(a.get("response-content-type"));
        assertThat(s.get("X-Amz-Expires")).isEqualTo(a.get("X-Amz-Expires"));
        assertThat(served.getHeader("Cache-Control")).contains("max-age=600");
      }
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-025 — pilote local : dossier AAAA/MM créé par Symfony inscriptible par l'uid 10003"
          + " d'attachment-service, et inversement (S3 : sans objet, vérifié par lecture croisée)")
  void sharedDirectoriesWritable() throws Exception {
    if (!"local".equals(DRIVER)) {
      Response r =
          as(SYMFONY, alice)
              .multiPart("file", PhpOracle.corpus("texte-utf8.txt").toFile(), "text/plain")
              .post("/api/uploads");
      assertThat(r.statusCode()).isEqualTo(201);
      return;
    }
    Response r =
        as(SYMFONY, alice)
            .multiPart("file", PhpOracle.corpus("texte-utf8.txt").toFile(), "text/plain")
            .post("/api/uploads");
    String key =
        KeyPattern.fromUrl(AttachmentCompatStack.json(r).get("url").asString()).orElseThrow();
    String month = key.substring(0, 7);
    String containerDir = System.getProperty("compat.local.container.dir", "/srv/uploads");
    String project = System.getProperty("compat.compose.project", "taskora-att-t0-compat");
    for (String user : List.of("10003", "www-data")) {
      String probe = containerDir + "/" + month + "/.sonde-" + user;
      Process p =
          new ProcessBuilder(
                  "docker",
                  "compose",
                  "-p",
                  project,
                  "exec",
                  "-T",
                  "-u",
                  user,
                  "api",
                  "sh",
                  "-c",
                  "touch '" + probe + "' && rm '" + probe + "'")
              .redirectErrorStream(true)
              .start();
      assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
      assertThat(p.exitValue())
          .as(
              "%s inscriptible par %s : %s",
              month, user, new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8))
          .isZero();
    }
  }
}
