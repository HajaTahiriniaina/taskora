package com.taskora.attachment.contract;

import io.restassured.response.Response;
import java.sql.SQLException;
import java.util.List;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-ATTACH-025 et SC-ATTACH-038 — objets et lignes écrits par Symfony : diffusés par {@code
 * /uploads} et {@code /content}, puis renommés et supprimés, sans réponse périmée.
 */
final class SharedObjectsCorpus {
  private static final List<String> PIECES = List.of("png", "pdf", "svg", "csv", "comment");

  private SharedObjectsCorpus() {}

  static void run(AttachmentWorld w, ObjectNode out) throws SQLException {
    for (String piece : PIECES) {
      deliveries(w, out, "avant", piece);
    }
    String loose = w.uploadsPrefix() + "/" + w.id("loose");
    for (String method : List.of("GET", "HEAD")) {
      out.set("partagé | objet sans ligne " + method, w.reply(w.as(null).request(method, loose)));
    }

    String pdf = "/api/attachments/" + w.id("pdf");
    out.set(
        "partagé | renommage",
        w.reply(
            w.as("alice")
                .contentType("application/json")
                .body("{\"name\":\"Renommé é.pdf\"}")
                .patch(pdf)));
    deliveries(w, out, "après renommage", "pdf");

    for (String piece : List.of("csv", "png")) {
      String[] keys =
          w.rows("SELECT storage_key, thumb_key FROM taskora.attachment WHERE id = " + w.id(piece))
              .getFirst();
      Response delete = w.as("alice").delete("/api/attachments/" + w.id(piece));
      out.set("partagé | suppression " + piece, w.reply(delete));
      out.put("partagé | objet " + piece + " restant", w.store().exists(keys[0]));
      out.put(
          "partagé | miniature " + piece + " restante",
          keys[1] != null && w.store().exists(keys[1]));
      out.set(
          "partagé | contenu supprimé " + piece,
          w.reply(w.as("alice").get("/api/attachments/" + w.id(piece) + "/content")));
    }
    out.set(
        "partagé | liste finale",
        w.reply(w.as("alice").get("/api/cards/" + w.id("card") + "/attachments")));
  }

  private static void deliveries(AttachmentWorld w, ObjectNode out, String pass, String piece)
      throws SQLException {
    String[] row =
        w.rows("SELECT storage_key, thumb_key FROM taskora.attachment WHERE id = " + w.id(piece))
            .getFirst();
    String upload = w.uploadsPrefix() + "/" + row[0];
    String content = "/api/attachments/" + w.id(piece) + "/content";
    String label = "partagé | " + pass + " " + piece + " ";
    for (String method : List.of("GET", "HEAD")) {
      out.set(label + method + " uploads", w.reply(w.as(null).request(method, upload)));
      out.set(
          label + method + " uploads download",
          w.reply(w.as(null).request(method, upload + "?download=1")));
      out.set(label + method + " content", w.reply(w.as("alice").request(method, content)));
    }
    out.set(label + "content non-membre", w.reply(w.as("eve").get(content)));
    out.set(label + "content sans jeton", w.reply(w.as(null).get(content)));
    out.put(label + "objet", Golden.sha256(w.store().read(row[0])));
    out.put(label + "options", w.store().options(row[0]).toString());
    if (row[1] != null) {
      out.set(label + "miniature", w.reply(w.as(null).get(w.uploadsPrefix() + "/" + row[1])));
      out.put(label + "options de miniature", w.store().options(row[1]).toString());
    }
  }
}
