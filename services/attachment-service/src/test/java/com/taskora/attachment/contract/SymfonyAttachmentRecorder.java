package com.taskora.attachment.contract;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T2Images;
import io.restassured.response.Response;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fait écrire par Symfony les objets et les lignes, les fige, puis enregistre ses réponses à {@link
 * AttachmentCorpus}. Un passage par pilote ({@code contract.driver}). Exécuté seulement par le
 * workflow retrait-enregistrement ({@code -Dtest=SymfonyAttachmentRecorder}). Données synthétiques.
 */
class SymfonyAttachmentRecorder {
  private final String symfony = Golden.property("contract.symfony.url");
  private final String driver = Golden.property("contract.driver");
  private final Map<String, String> tokens = new LinkedHashMap<>();
  private final ObjectNode actors = Golden.JSON.createObjectNode();
  private final ObjectNode ids = Golden.JSON.createObjectNode();
  private AttachmentWorld.Store store;

  private Response send(String who, String method, String path, Object body) {
    var spec = given().baseUri(symfony);
    if (who != null) {
      spec = spec.header("Authorization", "Bearer " + tokens.get(who));
    }
    if (body != null) {
      spec =
          spec.contentType("application/json; charset=UTF-8")
              .body(Golden.JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
    }
    Response r = spec.request(method, path);
    assertThat(r.statusCode()).as("%s %s : %s", method, path, r.asString()).isLessThan(300);
    return r;
  }

  private JsonNode json(Response r) {
    return Golden.JSON.readTree(r.asByteArray());
  }

  private int created(String path, Object body) {
    return json(send("alice", "POST", path, body)).get("id").asInt();
  }

  private void register(String alias, String name) {
    String email = alias + "@contrat-pj.exemple.test";
    JsonNode body =
        json(
            send(
                null,
                "POST",
                "/api/auth/register",
                Map.of("name", name, "email", email, "password", "motdepasse-contrat")));
    tokens.put(alias, body.get("token").asString());
    ObjectNode actor = actors.putObject(alias);
    actor.put("id", body.get("user").get("id").asInt());
    actor.put("email", email);
  }

  private JsonNode upload(String path, String name, byte[] bytes, String mime) {
    Response r =
        given()
            .baseUri(symfony)
            .header("Authorization", "Bearer " + tokens.get("alice"))
            .multiPart("file", name, bytes, mime)
            .post(path);
    assertThat(r.statusCode()).as("%s %s : %s", path, name, r.asString()).isEqualTo(201);
    return json(r);
  }

  private static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** {@code POST /api/uploads} : objet seul, sans ligne. */
  private JsonNode loose(String name, byte[] bytes) {
    return upload("/api/uploads", name, bytes, "application/octet-stream");
  }

  private static String key(JsonNode body) {
    return body.get("url").asString().substring("/uploads/".length());
  }

  /** Pièce jointe de commentaire (ligne avec comment_id, sans miniature). */
  private JsonNode commentPiece(int card, String name, byte[] bytes) {
    String url = loose(name, bytes).get("url").asString();
    JsonNode comment =
        json(
            send(
                "alice",
                "POST",
                "/api/cards/" + card + "/comments",
                Map.of("content", "<p><a href=\"" + url + "\">" + name + "</a></p>")));
    return comment.get("attachments").get(0);
  }

  private void seed(Connection db) throws Exception {
    register("alice", "Alice Contrat é \"<>&");
    register("eve", "Ève Étrangère");
    int board = created("/api/boards", Map.of("title", "Tableau PJ"));
    int list = created("/api/boards/" + board + "/lists", Map.of("title", "Liste"));
    String cards = "/api/lists/" + list + "/cards";
    int card = created(cards, Map.of("title", "Carte partagée"));
    ids.put("card", card);
    ids.put("card_t2", created(cards, Map.of("title", "Carte des envois")));

    String attachments = "/api/cards/" + card + "/attachments";
    ids.set("png", upload(attachments, "Image é.png", corpus("png.png"), "image/png").get("id"));
    ids.set(
        "pdf",
        upload(attachments, "Rapport final.pdf", corpus("pdf-minimal.pdf"), "application/pdf")
            .get("id"));
    ids.set("svg", upload(attachments, "logo.svg", corpus("image.svg"), "image/svg+xml").get("id"));
    ids.set("csv", upload(attachments, "donnees.csv", corpus("donnees.csv"), "text/csv").get("id"));
    ids.set("comment", commentPiece(card, "note é.txt", corpus("texte-utf8.txt")).get("id"));
    ids.put("loose", key(loose("libre é.pdf", corpus("pdf-minimal.pdf"))));

    byte[] ole = new byte[1024];
    System.arraycopy(
        new byte[] {
          (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
        },
        0,
        ole,
        0,
        8);
    Map<String, byte[]> files = new LinkedHashMap<>();
    files.put("png", T2Images.png(40, 30));
    files.put("pdf", corpus("pdf-minimal.pdf"));
    files.put("docx", corpus("document.docx"));
    files.put("xlsx", corpus("classeur.xlsx"));
    files.put("odt", corpus("texte.odt"));
    files.put("doc", ole);
    files.put("txt", corpus("texte-utf8.txt"));
    files.put("csv", corpus("donnees.csv"));
    files.put("svg", corpus("image.svg"));
    for (String f : StorageCorpus.FILES) {
      ids.put("f_" + f, key(loose("fichier." + f, files.get(f))));
    }
    for (String r :
        List.of(
            "1_0",
            "1001_0",
            "1001_1",
            "5000_0",
            "5000_1",
            "rejeu_1",
            "rejeu_1001",
            "rejeu_5000",
            "danger")) {
      ids.put("r_" + r, key(loose("lot.pdf", corpus("pdf-minimal.pdf"))));
    }
    thumbnails(db, created(cards, Map.of("title", "Carte des miniatures")), cards);
  }

  private void thumbnails(Connection db, int card, String cards) throws Exception {
    byte[] png = T2Images.png(1200, 900);
    byte[] pdf = corpus("pdf-minimal.pdf");
    Map<String, JsonNode> pieces = new LinkedHashMap<>();
    pieces.put("png", commentPiece(card, "a.png", png));
    pieces.put(
        "jpeg",
        commentPiece(card, "b.jpg", T2Images.withOrientation(T2Images.jpeg(1600, 1200), 6)));
    pieces.put("gif", commentPiece(card, "c.gif", T2Images.gif(1000, 800)));
    pieces.put("petite", commentPiece(card, "d.png", T2Images.flatPng(300, 200)));
    pieces.put("pdf", commentPiece(card, "e.pdf", pdf));
    for (String name :
        List.of("jpeg_declare_png", "absent", "hors_motif", "mime", "vide", "zero", "connue")) {
      pieces.put(name, commentPiece(card, name + ".png", png));
    }
    pieces.put("zero_pdf", commentPiece(card, "l.pdf", pdf));
    int trashed = created(cards, Map.of("title", "Carte jetée"));
    pieces.put("corbeille", commentPiece(trashed, "n.png", png));
    send("alice", "DELETE", "/api/cards/" + trashed, null);

    String jpeg = key(pieces.get("jpeg_declare_png"));
    store.write(jpeg, T2Images.jpeg(1600, 1200), store.options(jpeg));
    String absent = key(pieces.get("absent"));
    remove(absent);
    Map<String, String> updates =
        Map.of(
            "hors_motif", "storage_key = 'legacy/contrat.png'",
            "mime", "mime_type = 'application/pdf'",
            "vide", "thumb_key = ''",
            "zero", "thumb_key = '0'",
            "zero_pdf", "thumb_key = '0'",
            "connue", "thumb_key = '2026/12/0123456789abcdef0123456789abcdef/thumb.webp'");
    for (var u : updates.entrySet()) {
      try (Statement s = db.createStatement()) {
        s.executeUpdate(
            "UPDATE attachment SET "
                + u.getValue()
                + " WHERE id = "
                + pieces.get(u.getKey()).get("id").asInt());
      }
    }
    assertThat(pieces.keySet()).containsAll(StorageCorpus.THUMBNAILS);
    pieces.forEach((name, piece) -> ids.set("t_" + name, piece.get("id")));
  }

  private void remove(String key) {
    if (store instanceof LocalStore local) {
      local.remove(key);
    } else {
      S3Http.send("DELETE", key, new byte[0], Map.of());
    }
  }

  /** Objets référencés par les lignes et par les identifiants, avec leurs options. */
  private void freeze(Connection db, ObjectNode golden) throws Exception {
    Set<String> keys = new LinkedHashSet<>();
    ids.properties()
        .forEach(e -> {
          if (e.getValue().isString() && e.getValue().asString().contains("/")) {
            keys.add(e.getValue().asString());
          }
        });
    try (Statement s = db.createStatement();
        ResultSet rs =
            s.executeQuery("SELECT storage_key, thumb_key, preview_key FROM attachment")) {
      while (rs.next()) {
        for (int i = 1; i <= 3; i++) {
          if (rs.getString(i) != null && rs.getString(i).matches("\\d{4}/.+")) {
            keys.add(rs.getString(i));
          }
        }
      }
    }
    ObjectNode objects = golden.putObject("objects");
    ObjectNode blobs = golden.putObject("blobs");
    for (String key : keys) {
      if (!store.exists(key)) {
        continue;
      }
      byte[] bytes = store.read(key);
      String blob = Golden.sha256(bytes);
      blobs.put(blob, Base64.getEncoder().encodeToString(bytes));
      ObjectNode object = objects.putObject(key);
      object.put("blob", blob);
      ObjectNode options = object.putObject("options");
      store.options(key).forEach(options::put);
    }
  }

  @Test
  @DisplayName("SC-RETRAIT-015 — enregistrement des objets, des lignes et des réponses de Symfony")
  void record() throws Exception {
    store = "local".equals(driver) ? new LocalStore() : new S3Http();
    try (Connection db =
        DriverManager.getConnection(
            Golden.property("contract.db.url"), "root", System.getenv("CONTRACT_DB_PASSWORD"))) {
      seed(db);
      ObjectNode golden = Golden.JSON.createObjectNode();
      golden.set("actors", actors);
      golden.set("ids", ids);
      golden.set("dataset", Golden.dump(db));
      freeze(db, golden);
      golden.set(
          "observations",
          AttachmentCorpus.run(
              new AttachmentWorld(
                  symfony,
                  driver,
                  "local".equals(driver) ? "/index.php/uploads" : "/uploads",
                  System.getenv("INTERNAL_SECRET_BOARD_TO_ATTACHMENT"),
                  tokens,
                  ids,
                  db,
                  store)));
      Golden.write("symfony-attachment-" + driver + ".json", golden);
    }
  }

  /** Fichiers de Symfony en pilote local : lus et modifiés dans le conteneur {@code api}. */
  private static final class LocalStore implements AttachmentWorld.Store {
    private static final String ROOT = "/app/public/uploads/";

    private static byte[] exec(byte[] input, String script, String key) {
      List<String> command =
          new ArrayList<>(
              List.of(
                  "docker",
                  "compose",
                  "-p",
                  Golden.property("contract.compose.project"),
                  "exec",
                  "-T",
                  "api",
                  "sh",
                  "-c",
                  script,
                  "sh",
                  ROOT + key));
      try {
        Process p = new ProcessBuilder(command).start();
        p.getOutputStream().write(input);
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readAllBytes();
        assertThat(p.waitFor()).as("commande dans api").isZero();
        return out;
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }

    @Override
    public boolean exists(String key) {
      return "oui"
          .equals(
              new String(
                      exec(new byte[0], "if [ -f \"$1\" ]; then echo oui; fi", key),
                      StandardCharsets.UTF_8)
                  .strip());
    }

    @Override
    public byte[] read(String key) {
      return exec(new byte[0], "cat \"$1\"", key);
    }

    @Override
    public Map<String, String> options(String key) {
      return Map.of();
    }

    @Override
    public void write(String key, byte[] bytes, Map<String, String> options) {
      exec(bytes, "cat > \"$1\"", key);
    }

    void remove(String key) {
      exec(new byte[0], "rm \"$1\"", key);
    }
  }

  /** Émulateur S3 de la pile, par HTTP simple (il ne contrôle pas les signatures). */
  private static final class S3Http implements AttachmentWorld.Store {
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    static HttpResponse<byte[]> send(
        String method, String key, byte[] body, Map<String, String> headers) {
      var builder =
          HttpRequest.newBuilder(
                  URI.create(Golden.property("contract.s3.url") + "/taskora-ci/ci-pref/" + key))
              .method(method, HttpRequest.BodyPublishers.ofByteArray(body));
      headers.forEach(builder::header);
      try {
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      }
    }

    @Override
    public boolean exists(String key) {
      int status = send("HEAD", key, new byte[0], Map.of()).statusCode();
      assertThat(status).as("HEAD de l'émulateur").isIn(200, 404);
      return status == 200;
    }

    @Override
    public byte[] read(String key) {
      var r = send("GET", key, new byte[0], Map.of());
      assertThat(r.statusCode()).as("GET de l'émulateur").isEqualTo(200);
      return r.body();
    }

    @Override
    public Map<String, String> options(String key) {
      var h = send("HEAD", key, new byte[0], Map.of()).headers();
      Map<String, String> out = new TreeMap<>();
      h.firstValue("content-type").ifPresent(v -> out.put("content-type", v));
      h.firstValue("cache-control").ifPresent(v -> out.put("cache-control", v));
      h.firstValue("x-amz-server-side-encryption").ifPresent(v -> out.put("sse", v));
      return out;
    }

    @Override
    public void write(String key, byte[] bytes, Map<String, String> options) {
      Map<String, String> headers = new LinkedHashMap<>();
      options.forEach(
          (k, v) -> headers.put("sse".equals(k) ? "x-amz-server-side-encryption" : k, v));
      assertThat(send("PUT", key, bytes, headers).statusCode()).isEqualTo(200);
    }
  }
}
