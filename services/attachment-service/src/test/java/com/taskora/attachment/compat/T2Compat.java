package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.DRIVER;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.adapter.out.detection.TikaContentTypeDetector;
import com.taskora.attachment.adapter.out.storage.LocalObjectStorage;
import com.taskora.attachment.adapter.out.storage.S3ObjectStorage;
import com.taskora.attachment.adapter.out.storage.S3StorageSettings;
import com.taskora.attachment.adapter.out.text.IcuAsciiSlugger;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.StorageKey;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Outillage commun des passes de compatibilité de T2 : deux « côtés » (Symfony et
 * attachment-service) sur la même base et le même stockage, avec des cartes jumelles (une par côté)
 * pour que les écritures de l'un ne perturbent pas l'autre, le stockage partagé, et la comparaison
 * de réponses d'écriture (arbre JSON hors identifiant, aléa de l'URL, date à 2 s près, type des non
 * affichables).
 */
final class T2Compat {
  /**
   * Extensions dont le type est contrôlé par {@code Uploads::INLINE} (DV-7 : les autres sont
   * libres).
   */
  static final Set<String> INLINE_EXTENSIONS = Set.of("png", "jpg", "gif", "webp", "pdf");

  private static ObjectStoragePort storage;

  private T2Compat() {}

  /** Un côté du miroir : amont, carte jumelle, compte. */
  record Side(String name, String base, int card, Account alice, Account eve) {
    RequestSpecification spec(Account who) {
      RequestSpecification s = as(base, who).header("Host", T1MirrorSeed.HOST);
      return s;
    }

    /** Téléverse un fichier sur la carte jumelle (compte Alice). */
    Response upload(String filename, String mime, byte[] bytes) {
      return spec(alice)
          .multiPart("file", filename, bytes, mime)
          .post("/api/cards/" + card + "/attachments");
    }

    /** Pièce jointe créée par {@link #upload} ; échoue si le statut n'est pas 201. */
    JsonNode uploaded(String filename, String mime, byte[] bytes) {
      Response r = upload(filename, mime, bytes);
      assertThat(r.statusCode()).as("%s : %s", name, r.asString()).isEqualTo(201);
      return AttachmentCompatStack.json(r);
    }
  }

  /** Les deux côtés, avec cartes jumelles et comptes d'Alice (membre) et d'Eve (étrangère). */
  record Pair(Side symfony, Side attachment) {
    static Pair setUp(String label) {
      Account alice = AttachmentCompatStack.register("Alice " + label);
      Account eve = AttachmentCompatStack.register("Eve " + label);
      int cardS = AttachmentCompatStack.card(alice);
      int cardA = AttachmentCompatStack.card(alice);
      return new Pair(
          new Side("symfony", SYMFONY, cardS, alice, eve),
          new Side("attachment", ATTACHMENT, cardA, alice, eve));
    }
  }

  /** Stockage partagé (mêmes propriétés que {@code StorageInteropCompatTest}). */
  static synchronized ObjectStoragePort storage() {
    if (storage == null) {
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
    return storage;
  }

  /** Clé de stockage d'un {@code url} ou {@code thumbUrl}. */
  static StorageKey key(String url) {
    return StorageKey.of(KeyPattern.fromUrl(url).orElseThrow());
  }

  /** Octets d'un objet du stockage partagé. */
  static byte[] bytes(String url) throws IOException {
    try (InputStream in = storage().openStream(key(url))) {
      return in.readAllBytes();
    }
  }

  /** Dimensions d'une miniature stockée (en-tête WebP). */
  static Optional<ImageDimensions> dimensions(String thumbUrl) throws IOException {
    try (InputStream in = storage().openStream(key(thumbUrl))) {
      return ImageHeaderProbe.probe(in);
    }
  }

  /** Extension finale d'une clé. */
  static String extension(String url) {
    String name = url.substring(url.lastIndexOf('/') + 1);
    int dot = name.lastIndexOf('.');
    return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
  }

  private static String hexless(String url) {
    return url == null ? null : url.replaceAll("/[0-9a-f]{32}/", "/{hex}/");
  }

  /**
   * Compare deux réponses de succès d'écriture ({@code 200} ou {@code 201}) : même statut, mêmes
   * en-têtes (hors transport et {@code Content-Length}), arbre JSON identique hors {@code id}, aléa
   * de {@code url}/{@code thumbUrl} et {@code createdAt} (à 2 s près, même décalage), et {@code
   * mime} des fichiers non affichables (DV-7).
   */
  static void assertSameSuccess(String label, Response sf, Response at) {
    assertThat(at.statusCode()).as("%s : statut", label).isEqualTo(sf.statusCode());
    assertThat(at.getHeader("Content-Type"))
        .as("%s : Content-Type", label)
        .isEqualTo(sf.getHeader("Content-Type"));
    assertThat(at.getHeader("Cache-Control"))
        .as("%s : Cache-Control", label)
        .isEqualTo(sf.getHeader("Cache-Control"));
    JsonNode a = AttachmentCompatStack.json(sf);
    JsonNode b = AttachmentCompatStack.json(at);
    assertThat(b.has("thumbUrl") && !b.get("thumbUrl").isNull())
        .as("%s : présence de thumbUrl", label)
        .isEqualTo(a.has("thumbUrl") && !a.get("thumbUrl").isNull());
    if (a.has("createdAt")) {
      OffsetDateTime sa = OffsetDateTime.parse(a.get("createdAt").asString());
      OffsetDateTime sb = OffsetDateTime.parse(b.get("createdAt").asString());
      assertThat(sb.getOffset()).as("%s : décalage", label).isEqualTo(sa.getOffset());
      assertThat(Duration.between(sa, sb).abs())
          .as("%s : createdAt", label)
          .isLessThanOrEqualTo(Duration.ofSeconds(2));
    }
    assertThat(normalize(b)).as("%s : arbre JSON", label).isEqualTo(normalize(a));
  }

  private static JsonNode normalize(JsonNode node) {
    ObjectNode copy = ((ObjectNode) node).deepCopy();
    copy.remove("id");
    copy.remove("createdAt");
    for (String f : new String[] {"url", "thumbUrl"}) {
      if (copy.has(f) && !copy.get(f).isNull()) {
        copy.put(f, hexless(copy.get(f).asString()));
      }
    }
    String ext = copy.has("url") ? extension(copy.get("url").asString()) : "";
    if (copy.has("mime") && !INLINE_EXTENSIONS.contains(ext)) {
      copy.remove("mime");
    }
    return copy;
  }

  /** Même miniature des deux côtés : même présence, mêmes dimensions. */
  static void assertSameThumbnail(String label, JsonNode sf, JsonNode at) throws IOException {
    boolean s = !sf.get("thumbUrl").isNull();
    assertThat(!at.get("thumbUrl").isNull()).as("%s : thumbUrl présent", label).isEqualTo(s);
    if (s) {
      assertThat(dimensions(at.get("thumbUrl").asString()))
          .as("%s : dimensions de la miniature", label)
          .isEqualTo(dimensions(sf.get("thumbUrl").asString()));
    }
  }
}
