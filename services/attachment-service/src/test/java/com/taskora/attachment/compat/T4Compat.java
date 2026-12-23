package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.JSON;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static com.taskora.attachment.compat.AttachmentCompatStack.json;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import com.taskora.attachment.domain.model.KeyPattern;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;

/**
 * Outillage commun des passes de compatibilité de T4 (port de stockage de board) : données semées
 * sous le préfixe {@code t4-compat-} par les API publiques, appels des trois endpoints internes, et
 * contrôle en base de la pile jetable.
 */
final class T4Compat {
  static final String PREFIX = "t4-compat-";
  static final String SECRET_HEADER = "X-Internal-Secret";
  static final String INSPECT = "/internal/storage/inspect";
  static final String RELEASE = "/internal/storage/release";
  static final String THUMB_KEY = "^\\d{4}/\\d{2}/[a-f0-9]{32}/thumb\\.webp$";
  private static final String PASSWORD = "motdepasse-compat-" + UUID.randomUUID();

  private T4Compat() {}

  /** Fichier téléversé par Symfony. */
  record Stored(String key, String url) {}

  /** Pièce jointe d'une carte. */
  record Piece(long id, String key, String thumbKey) {
    /** Original, puis miniature si elle existe. */
    List<String> keys() {
      return thumbKey == null ? List.of(key) : List.of(key, thumbKey);
    }
  }

  static String thumbnailPath(Object id) {
    return "/internal/attachments/" + id + "/thumbnail";
  }

  /** Secret que board envoie à l'adresse fixe (accepté par les deux amonts). */
  static String secret() {
    return AttachmentCompatStack.secret("INTERNAL_SECRET_BOARD_TO_ATTACHMENT");
  }

  static Account register(String name) {
    String email = PREFIX + UUID.randomUUID() + "@exemple.test";
    Response r =
        given()
            .baseUri(SYMFONY)
            .contentType("application/json")
            .body(
                JSON.writeValueAsString(
                    java.util.Map.of("name", PREFIX + name, "email", email, "password", PASSWORD)))
            .post("/api/auth/register");
    assertThat(r.statusCode()).as("inscription : %s", r.asString()).isEqualTo(201);
    JsonNode b = json(r);
    return new Account(b.get("user").get("id").asInt(), email, b.get("token").asString());
  }

  private static int created(Account a, String path, String title) {
    Response r =
        as(SYMFONY, a)
            .contentType("application/json")
            .body("{\"title\":\"" + PREFIX + title + "\"}")
            .post(path);
    assertThat(r.statusCode()).as("%s : %s", path, r.asString()).isEqualTo(201);
    return json(r).get("id").asInt();
  }

  static int card(Account a) {
    int board = created(a, "/api/boards", "tableau");
    int list = created(a, "/api/boards/" + board + "/lists", "liste");
    return created(a, "/api/lists/" + list + "/cards", "carte");
  }

  /** {@code POST /api/uploads} par Symfony : objet dans le stockage, aucune ligne en base. */
  static Stored upload(Account a, String name, byte[] bytes) {
    Response r =
        as(SYMFONY, a)
            .multiPart("file", name, bytes, "application/octet-stream")
            .post("/api/uploads");
    assertThat(r.statusCode()).as("téléversement : %s", r.asString()).isEqualTo(201);
    String url = json(r).get("url").asString();
    return new Stored(KeyPattern.fromUrl(url).orElseThrow(), url);
  }

  /** Contenu d'un commentaire qui cite un fichier. */
  static String commentBody(Stored file, String label) {
    return JSON.writeValueAsString(
        java.util.Map.of("content", "<p><a href=\"" + file.url() + "\">" + label + "</a></p>"));
  }

  static Piece piece(JsonNode attachment) {
    JsonNode thumb = attachment.get("thumbUrl");
    return new Piece(
        attachment.get("id").asLong(),
        KeyPattern.fromUrl(attachment.get("url").asString()).orElseThrow(),
        thumb == null || thumb.isNull()
            ? null
            : KeyPattern.fromUrl(thumb.asString()).orElseThrow());
  }

  /** Pièce jointe de commentaire écrite par Symfony : jamais de miniature à la création. */
  static Piece commentPiece(Account a, int card, String name, byte[] bytes) {
    Stored file = upload(a, name, bytes);
    Response r =
        as(SYMFONY, a)
            .contentType("application/json")
            .body(commentBody(file, name))
            .post("/api/cards/" + card + "/comments");
    assertThat(r.statusCode()).as("commentaire : %s", r.asString()).isEqualTo(201);
    JsonNode attachments = json(r).get("attachments");
    assertThat(attachments.size()).as("pièce jointe du commentaire").isEqualTo(1);
    Piece piece = piece(attachments.get(0));
    assertThat(piece.thumbKey()).as("aucune miniature à la création").isNull();
    return piece;
  }

  private static RequestSpecification internal(String base, String secret) {
    RequestSpecification spec = given().baseUri(base).redirects().follow(false);
    return secret == null ? spec : spec.header(SECRET_HEADER, secret);
  }

  /** {@code POST} d'un corps brut avec un secret choisi ({@code null} : sans en-tête). */
  static Response post(String base, String path, String secret, byte[] body) {
    return internal(base, secret).contentType("application/json").body(body).post(path);
  }

  static Response post(String base, String path, String body) {
    return post(base, path, secret(), body.getBytes(StandardCharsets.UTF_8));
  }

  static String inspectBody(List<String> keys) {
    return JSON.writeValueAsString(java.util.Map.of("keys", keys));
  }

  static String releaseBody(String eventId, List<String> keys) {
    return JSON.writeValueAsString(java.util.Map.of("eventId", eventId, "keys", keys));
  }

  static Response inspect(String base, List<String> keys) {
    return post(base, INSPECT, inspectBody(keys));
  }

  static Response release(String base, String eventId, List<String> keys) {
    return post(base, RELEASE, releaseBody(eventId, keys));
  }

  static Response thumbnail(String base, Object id) {
    return internal(base, secret()).post(thumbnailPath(id));
  }

  /** {@code {released, skipped}} d'une réponse 200. */
  static void assertCounts(String label, Response r, int released, int skipped) {
    assertThat(r.statusCode()).as("%s : %s", label, r.asString()).isEqualTo(200);
    assertThat(json(r))
        .as(label)
        .isEqualTo(JSON.readTree("{\"released\":" + released + ",\"skipped\":" + skipped + "}"));
  }

  static boolean exists(String key) {
    return T2Compat.storage().exists(T2Compat.key("/uploads/" + key));
  }

  static void assertPresent(List<String> keys) {
    for (String key : keys) {
      assertThat(exists(key)).as("objet présent avant la suppression").isTrue();
    }
  }

  static void assertGone(String label, List<String> keys) {
    List<Integer> left = new ArrayList<>();
    for (int i = 0; i < keys.size(); i++) {
      if (exists(keys.get(i))) {
        left.add(i);
      }
    }
    assertThat(left).as("%s : objets restants (rang dans la liste)", label).isEmpty();
  }

  /** Remplace l'objet d'une clé (mêmes droits en local, même type déclaré en S3). */
  static void overwrite(String key, byte[] bytes, String contentType) {
    try {
      Path file = Files.createTempFile(PREFIX, "");
      try {
        Files.write(file, bytes);
        T2Compat.storage().put(T2Compat.key("/uploads/" + key), file, contentType);
      } finally {
        Files.deleteIfExists(file);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static void delete(String key) {
    T2Compat.storage().delete(T2Compat.key("/uploads/" + key));
  }

  /**
   * Requête SQL sur la base de la pile jetable ({@code docker compose exec database} : le mot de
   * passe reste dans le conteneur). Rend la sortie sans en-tête de colonnes.
   */
  static String sql(String query) {
    String project = System.getProperty("compat.compose.project", "taskora-att-t0-compat");
    try {
      Process p =
          new ProcessBuilder(
                  "docker",
                  "compose",
                  "-p",
                  project,
                  "exec",
                  "-T",
                  "database",
                  "sh",
                  "-c",
                  "mariadb -uroot -p\"$MARIADB_ROOT_PASSWORD\" --batch --skip-column-names -e \"$0\"",
                  query)
              .redirectErrorStream(true)
              .start();
      String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertThat(p.waitFor(Duration.ofMinutes(1).toMillis(), TimeUnit.MILLISECONDS))
          .as("requête SQL de test terminée")
          .isTrue();
      assertThat(p.exitValue()).as("requête SQL de test : %s", out).isZero();
      return out.strip();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("requête SQL de test interrompue");
    }
  }

  /** Les deux amonts, appelés directement. */
  static List<String> upstreams() {
    return List.of(SYMFONY, ATTACHMENT);
  }
}
