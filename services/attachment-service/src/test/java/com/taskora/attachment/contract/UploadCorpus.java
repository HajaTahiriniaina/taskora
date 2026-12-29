package com.taskora.attachment.contract;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T2Images;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-ATTACH-049 — envois, refus, renommages et suppressions de T2 : réponses, objets écrits et
 * lignes {@code attachment} et {@code activity}. Divergences nommées du miroir : DV-2 et DV-7
 * (champs exclus ci-dessous) ; DV-12, DV-15 à DV-18 restent hors corpus, prouvées par les tests
 * propres au service.
 */
final class UploadCorpus {
  private static final Set<String> INLINE_EXTENSIONS = Set.of("png", "jpg", "gif", "webp", "pdf");

  private UploadCorpus() {}

  /** Fichier envoyé ; {@code divergence} non nul : exclu de la comparaison, nommé. */
  record Upload(String label, String filename, String mime, byte[] bytes, String divergence) {
    @Override
    public String toString() {
      return label;
    }
  }

  private static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  static List<Upload> uploads() {
    List<Upload> u = new ArrayList<>();
    byte[] pdf = corpus("pdf-minimal.pdf");
    u.add(new Upload("001 PDF", "Rapport final.pdf", "application/octet-stream", pdf, null));
    u.add(new Upload("002 vide", "vide.bin", "application/octet-stream", new byte[0], null));
    u.add(new Upload("003 HTML nommé png", "photo.png", "image/png", corpus("page.html"), null));
    u.add(new Upload("003 SVG", "logo.svg", "image/svg+xml", corpus("image.svg"), null));
    u.add(
        new Upload(
            "003 JPEG .exe",
            "image.jpeg.exe",
            "application/octet-stream",
            corpus("jpeg-sans-exif.jpg"),
            null));
    u.add(
        new Upload("003 PDF nommé jpg", "faux.jpg", "image/jpeg", corpus("pdf-renomme.jpg"), null));
    u.add(
        new Upload(
            "003 GIF nommé webp", "anim.webp", "image/webp", corpus("gif-renomme.webp"), null));
    u.add(
        new Upload(
            "003 docx",
            "lettre.docx",
            "application/octet-stream",
            corpus("document.docx"),
            "DV-7"));
    u.add(new Upload("003 csv", "donnees.csv", "text/csv", corpus("donnees.csv"), "DV-7"));
    u.add(
        new Upload(
            "005 JPEG EXIF 6",
            "paysage.jpg",
            "image/jpeg",
            T2Images.withOrientation(T2Images.jpeg(4000, 3000), 6),
            null));
    u.add(
        new Upload("005 PNG 300x200", "petit.png", "image/png", T2Images.flatPng(300, 200), null));
    u.add(new Upload("005 PNG 700x10", "bande.png", "image/png", T2Images.flatPng(700, 10), null));
    u.add(
        new Upload(
            "005 PNG lourd 600x600", "lourde.png", "image/png", T2Images.noisePng(600, 600), null));
    u.add(new Upload("005 GIF 1000x800", "anim.gif", "image/gif", T2Images.gif(1000, 800), null));
    u.add(new Upload("005 PNG 70 Mpx", "geant.png", "image/png", corpus("png-geant.png"), null));
    u.add(
        new Upload(
            "005 PNG corrompu",
            "abime.png",
            "image/png",
            T2Images.corruptedAfterHeader(T2Images.noisePng(1000, 800)),
            null));
    u.add(new Upload("045 dossier/sous/b.pdf", "dossier/sous/b.pdf", "application/pdf", pdf, null));
    u.add(new Upload("045 C:\\x\\c.pdf", "C:\\x\\c.pdf", "application/pdf", pdf, null));
    u.add(new Upload("045 blancs", "   ", "text/plain", corpus("texte-utf8.txt"), null));
    u.add(new Upload("045 .htaccess", ".htaccess", "text/plain", corpus("texte-utf8.txt"), null));
    u.add(
        new Upload(
            "045 accents",
            "Échéancier été.xlsx",
            "application/octet-stream",
            corpus("classeur.xlsx"),
            "DV-7"));
    u.add(
        new Upload(
            "045 300 caractères",
            "n".repeat(296) + ".txt",
            "text/plain",
            corpus("texte-utf8.txt"),
            null));
    u.add(
        new Upload(
            "045 130 sans extension",
            "m".repeat(130),
            "text/plain",
            corpus("texte-utf8.txt"),
            null));
    u.add(
        new Upload(
            "045 non latin", "日本語のファイル.txt", "text/plain", corpus("texte-utf8.txt"), "DV-2"));
    return u;
  }

  /** Cas joué des deux côtés. */
  record Case(String label, Function<AttachmentWorld, Response> run) {
    @Override
    public String toString() {
      return label;
    }
  }

  private static Case bodyCase(String label, String contentType, byte[] body) {
    return new Case(
        label,
        s ->
            s.as("alice")
                .contentType(contentType == null ? "text/plain" : contentType)
                .body(body)
                .post("/api/cards/" + s.id("card_t2") + "/attachments"));
  }

  static Stream<Case> refusals() {
    byte[] pdf = corpus("pdf-minimal.pdf");
    List<Case> c = new ArrayList<>();
    c.add(
        new Case(
            "002 file absent",
            s ->
                s.as("alice")
                    .multiPart("autre", "x")
                    .post("/api/cards/" + s.id("card_t2") + "/attachments")));
    c.add(
        new Case(
            "002 champ texte",
            s ->
                s.as("alice")
                    .multiPart("file", "pas un fichier")
                    .post("/api/cards/" + s.id("card_t2") + "/attachments")));
    c.add(
        new Case(
            "045 file[]",
            s ->
                s.as("alice")
                    .multiPart("file[]", "x.pdf", pdf, "application/pdf")
                    .post("/api/cards/" + s.id("card_t2") + "/attachments")));
    c.add(bodyCase("045 corps non multipart", "application/json", "{\"file\":1}".getBytes()));
    c.add(bodyCase("045 corps texte", "text/plain", "x".getBytes()));
    c.add(
        new Case(
            "004 /api/uploads file absent",
            s -> s.as("alice").multiPart("autre", "x").post("/api/uploads")));
    c.add(
        new Case(
            "004 /api/uploads sans jeton",
            s ->
                s.as(null)
                    .multiPart("file", "x.pdf", pdf, "application/pdf")
                    .post("/api/uploads")));
    c.add(
        new Case(
            "017 non-membre POST",
            s ->
                s.as("eve")
                    .multiPart("file", "x.pdf", pdf, "application/pdf")
                    .post("/api/cards/" + s.id("card_t2") + "/attachments")));
    c.add(
        new Case(
            "017 non-membre GET",
            s -> s.as("eve").get("/api/cards/" + s.id("card_t2") + "/attachments")));
    c.add(
        new Case(
            "044 GET sans jeton",
            s -> s.as(null).get("/api/cards/" + s.id("card_t2") + "/attachments")));
    c.add(
        new Case(
            "044 POST sans jeton",
            s ->
                s.as(null)
                    .multiPart("file", "x.pdf", pdf, "application/pdf")
                    .post("/api/cards/" + s.id("card_t2") + "/attachments")));
    c.add(
        new Case(
            "044 jeton invalide",
            s ->
                s.as(null)
                    .header("Authorization", "Bearer abc.def.ghi")
                    .get("/api/cards/" + s.id("card_t2") + "/attachments")));
    for (String m : List.of("PUT", "PATCH", "DELETE", "OPTIONS")) {
      c.add(
          new Case(
              "044 405 " + m + " liste",
              s -> s.as("alice").request(m, "/api/cards/" + s.id("card_t2") + "/attachments")));
    }
    for (String m : List.of("GET", "PUT", "OPTIONS")) {
      c.add(
          new Case(
              "044 405 " + m + " /api/uploads", s -> s.as("alice").request(m, "/api/uploads")));
    }
    c.add(
        new Case(
            "044 PATCH sans jeton",
            s ->
                s.as(null)
                    .contentType("application/json")
                    .body("{}")
                    .patch("/api/attachments/999999999")));
    c.add(
        new Case(
            "017 PATCH inexistant",
            s ->
                s.as("alice")
                    .contentType("application/json")
                    .body("{\"name\":\"x\"}")
                    .patch("/api/attachments/999999999")));
    c.add(
        new Case("017 DELETE inexistant", s -> s.as("alice").delete("/api/attachments/999999999")));
    return c.stream();
  }

  static List<String[]> renames() {
    return List.of(
        new String[] {"Rapport final", "{\"name\":\"Rapport final\"}"},
        new String[] {"extension déjà présente", "{\"name\":\"final.docx\"}"},
        new String[] {"blancs", "{\"name\":\"  espace  \"}"},
        new String[] {"300 caractères", "{\"name\":\"" + "c".repeat(300) + "\"}"},
        new String[] {"nombre", "{\"name\":42}"},
        new String[] {"nom vide", "{\"name\":\"\"}"},
        new String[] {"corps vide", ""},
        new String[] {"JSON invalide", "{"},
        new String[] {"scalaire", "\"texte\""},
        new String[] {"liste", "[1]"},
        new String[] {"null", "{\"name\":null}"},
        new String[] {"booléen", "{\"name\":true}"});
  }

  static void run(AttachmentWorld w, ObjectNode out) throws SQLException {
    w.sql("ALTER TABLE taskora.attachment AUTO_INCREMENT = 5000");
    String card = "/api/cards/" + w.id("card_t2") + "/attachments";
    for (Upload u : uploads()) {
      Response r = w.as("alice").multiPart("file", u.filename(), u.bytes(), u.mime()).post(card);
      ObjectNode reply = w.reply(r);
      String label = "envoi | " + u.label();
      if (r.statusCode() == 201) {
        written(w, out, label, (ObjectNode) reply.get("body"), u);
      }
      out.set(label, reply);
    }
    Response loose =
        w.as("alice")
            .multiPart("file", "libre é.pdf", corpus("pdf-minimal.pdf"), "application/pdf")
            .post("/api/uploads");
    ObjectNode reply = w.reply(loose);
    if (loose.statusCode() == 201) {
      written(
          w,
          out,
          "envoi | 004 libre",
          (ObjectNode) reply.get("body"),
          new Upload("004", "", "", corpus("pdf-minimal.pdf"), null));
    }
    out.set("envoi | 004 /api/uploads", reply);

    for (Case c : refusals().toList()) {
      out.set("refus | " + c.label(), w.reply(c.run().apply(w)));
    }

    for (String[] rename : renames()) {
      Response created =
          w.as("alice")
              .multiPart("file", "rapport.pdf", corpus("pdf-minimal.pdf"), "application/pdf")
              .post(card);
      String id = Golden.JSON.readTree(created.asByteArray()).get("id").asString();
      ObjectNode renamed =
          w.reply(
              w.as("alice")
                  .contentType("application/json")
                  .body(rename[1])
                  .patch("/api/attachments/" + id));
      if (renamed.get("status").asInt() == 200) {
        stable((ObjectNode) renamed.get("body"));
      }
      out.set("renommage | " + rename[0], renamed);
    }

    for (String name : List.of("a-supprimer.png")) {
      Response created =
          w.as("alice")
              .multiPart("file", name, T2Images.noisePng(1000, 800), "image/png")
              .post(card);
      JsonNode body = Golden.JSON.readTree(created.asByteArray());
      String id = body.get("id").asString();
      out.set("suppression", w.reply(w.as("alice").delete("/api/attachments/" + id)));
      out.put("suppression | original restant", w.store().exists(key(body.get("url"))));
      out.put("suppression | miniature restante", w.store().exists(key(body.get("thumbUrl"))));
      out.set("suppression | rejouée", w.reply(w.as("alice").delete("/api/attachments/" + id)));
    }

    ObjectNode listing = w.reply(w.as("alice").get(card));
    listing.get("body").forEach(item -> stable((ObjectNode) item));
    out.set("liste", listing);
    rows(w, out);
  }

  /** Objet écrit : octets, options, miniature ; puis corps de la réponse rendu comparable. */
  private static void written(
      AttachmentWorld w, ObjectNode out, String label, ObjectNode body, Upload u) {
    String key = key(body.get("url"));
    out.put(label + " | octets identiques", Arrays.equals(w.store().read(key), u.bytes()));
    var options = new java.util.TreeMap<>(w.store().options(key));
    if (!INLINE_EXTENSIONS.contains(extension(key))) {
      options.remove("content-type");
    }
    out.put(label + " | options", options.toString());
    if (body.has("thumbUrl") && !body.get("thumbUrl").isNull()) {
      String thumb = key(body.get("thumbUrl"));
      out.put(label + " | miniature", w.dimensions(thumb));
      out.put(label + " | options de miniature", w.store().options(thumb).toString());
    }
    stable(body);
    if ("DV-2".equals(u.divergence())) {
      body.put("url", "{DV-2}");
    }
  }

  private static void stable(ObjectNode body) {
    if (body.has("id")) {
      body.put("id", "{id}");
    }
    if (body.has("createdAt")) {
      body.put("createdAt", "{date}" + body.get("createdAt").asString().substring(19));
    }
    String extension = body.has("url") ? extension(body.get("url").asString()) : "";
    for (String field : List.of("url", "thumbUrl")) {
      if (body.has(field) && !body.get(field).isNull()) {
        body.put(field, AttachmentWorld.hexless(body.get(field).asString()));
      }
    }
    if (body.has("mime") && !INLINE_EXTENSIONS.contains(extension)) {
      body.remove("mime");
    }
  }

  /** Lignes écrites sur la carte du corpus, sans identifiants ni dates. */
  private static void rows(AttachmentWorld w, ObjectNode out) throws SQLException {
    var pieces = out.putArray("lignes attachment");
    for (String[] row :
        w.rows(
            "SELECT name, storage_key, mime_type, size, thumb_key, preview_key, uploader_id,"
                + " comment_id FROM taskora.attachment WHERE card_id = "
                + w.id("card_t2")
                + " ORDER BY id")) {
      String extension = extension(row[1]);
      if (!INLINE_EXTENSIONS.contains(extension)) {
        row[2] = "{DV-7}";
      }
      row[1] =
          row[0].codePoints().anyMatch(c -> c > 0x2000)
              ? "{DV-2}"
              : AttachmentWorld.hexless(row[1]);
      row[4] = row[4] == null ? null : AttachmentWorld.hexless(row[4]);
      var line = pieces.addArray();
      for (String value : row) {
        line.add(value);
      }
    }
    var activity = out.putArray("lignes activity");
    for (String[] row :
        w.rows(
            "SELECT type, data, actor_id FROM taskora.activity WHERE card_id = "
                + w.id("card_t2")
                + " ORDER BY id")) {
      var line = activity.addArray();
      for (String value : row) {
        line.add(value);
      }
    }
  }

  private static String key(JsonNode url) {
    return url.asString().substring("/uploads/".length());
  }

  private static String extension(String path) {
    String name = path.substring(path.lastIndexOf('/') + 1);
    int dot = name.lastIndexOf('.');
    return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
  }
}
