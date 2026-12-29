package com.taskora.attachment.contract;

import static io.restassured.RestAssured.given;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-ATTACH-069 (volet miroir ; SC-ATTACH-061, 062, 064) — les trois endpoints du port de stockage
 * sur des objets et des lignes écrits par Symfony. Divergences nommées : DV-7 (local, type des
 * fichiers non affichables), DV-6 et DV-12 (hors corpus, prouvées par ReleaseStorageIT et
 * EnsureThumbnailIT). La bascule et le retour entre les deux amonts n'ont plus d'objet.
 */
final class StorageCorpus {
  static final List<String> FILES =
      List.of("png", "pdf", "docx", "xlsx", "odt", "doc", "txt", "csv", "svg");
  static final List<String> THUMBNAILS =
      List.of(
          "png",
          "jpeg",
          "gif",
          "petite",
          "pdf",
          "jpeg_declare_png",
          "absent",
          "hors_motif",
          "mime",
          "vide",
          "zero",
          "zero_pdf",
          "connue",
          "corbeille");
  private static final List<String> INLINE = List.of("png", "jpg", "gif", "webp", "pdf");
  private static final String INSPECT = "/internal/storage/inspect";
  private static final String RELEASE = "/internal/storage/release";
  private static final String MONTH = "2026/12/";

  private StorageCorpus() {}

  private static ObjectNode post(AttachmentWorld w, String path, String secret, String body) {
    var spec = given().baseUri(w.base()).redirects().follow(false);
    if (secret != null) {
      spec = spec.header("X-Internal-Secret", secret);
    }
    if (body != null) {
      spec = spec.contentType("application/json").body(body.getBytes(StandardCharsets.UTF_8));
    }
    ObjectNode reply = w.reply(spec.post(path));
    ((ObjectNode) reply.get("headers"))
        .retain(List.of("content-type", "cache-control", "www-authenticate"));
    return reply;
  }

  private static String json(Object value) {
    return Golden.JSON.writeValueAsString(value);
  }

  private static String absent(int i) {
    return MONTH + String.format("%032x", i) + "/absent.pdf";
  }

  static void run(AttachmentWorld w, ObjectNode out) throws SQLException {
    inspect(w, out);
    release(w, out);
    thumbnails(w, out);
  }

  private static void inspect(AttachmentWorld w, ObjectNode out) {
    List<String> present = FILES.stream().map(f -> w.id("f_" + f)).toList();
    List<String> outside =
        List.of(
            "../x",
            "/etc/x",
            "legacy/x.png",
            MONTH + "0123456789ABCDEF0123456789ABCDEF/x.pdf",
            MONTH + "0".repeat(32) + ".exe");
    List<String> fifty = new ArrayList<>(present);
    fifty.addAll(outside);
    for (int i = 100; fifty.size() < 50; i++) {
      fifty.add(absent(i));
    }
    List<List<String>> cases = new ArrayList<>();
    cases.add(present);
    List<String> missing = new ArrayList<>(List.of(absent(1), absent(2)));
    missing.addAll(outside);
    cases.add(missing);
    cases.add(List.of("0", "123"));
    cases.add(fifty);
    cases.add(List.of("é".repeat(255)));
    for (int i = 0; i < cases.size(); i++) {
      ObjectNode reply = post(w, INSPECT, w.secret(), json(java.util.Map.of("keys", cases.get(i))));
      if ("local".equals(w.driver()) && reply.get("status").asInt() == 200) {
        ObjectNode objects = (ObjectNode) reply.get("body").get("objects");
        for (String key : cases.get(i)) {
          String extension = key.substring(key.lastIndexOf('.') + 1);
          if (objects.get(key).isObject() && !INLINE.contains(extension)) {
            // DV-7 : le type est contrôlé à part (ReleaseStorageIT, InspectStorageIT).
            ((ObjectNode) objects.get(key)).remove("type");
          }
        }
      }
      out.set("inspect " + i, reply);
    }
    List<String> invalid =
        new ArrayList<>(
            List.of(
                "",
                "{}",
                "[]",
                "{\"keys\":null}",
                "{\"keys\":{}}",
                "{\"keys\":{\"0\":\"a\"}}",
                "{\"keys\":[]}",
                "{\"keys\":\"a\"}",
                "{\"keys\":[\"a\",\"a\"]}",
                "{\"keys\":[\"" + "a".repeat(256) + "\"]}",
                "{\"keys\":[1]}",
                "{\"keys\":[\"\"]}",
                "{",
                "\"keys\"",
                "null",
                "{\"keys\":[\"a\"]}{}",
                "\uFEFF{\"keys\":[\"a\"]}",
                "{\"keys\":[\"a\"],\"autre\":1}"));
    invalid.add(
        json(java.util.Map.of("keys", IntStream.range(0, 51).mapToObj(i -> "k" + i).toList())));
    for (int i = 0; i < invalid.size(); i++) {
      out.set("inspect invalide " + i, post(w, INSPECT, w.secret(), invalid.get(i)));
    }
    for (String path : List.of(INSPECT, RELEASE, "/internal/attachments/999999999/thumbnail")) {
      int i = 0;
      for (String secret : new String[] {null, "", "faux-secret-".repeat(4)}) {
        out.set("refus " + i++ + " " + path, post(w, path, secret, "{"));
      }
    }
  }

  private static String event(int i) {
    return String.format("6f1d2c3b-4a59-4e7f-8d6c-%012x", i);
  }

  private static void release(AttachmentWorld w, ObjectNode out) {
    int n = 0;
    for (int size : List.of(1, 1001, 5000)) {
      List<String> objects =
          IntStream.range(0, Math.min(size, 2)).mapToObj(i -> w.id("r_" + size + "_" + i)).toList();
      List<String> keys = new ArrayList<>(objects);
      for (int i = 1000; keys.size() < size; i++) {
        keys.add(absent(i));
      }
      if (size < 5000) {
        keys.add(objects.getFirst());
      }
      String event = event(++n);
      String label = "release " + size;
      out.set(
          label,
          post(w, RELEASE, w.secret(), json(java.util.Map.of("eventId", event, "keys", keys))));
      out.put(label + " restants", objects.stream().filter(k -> w.store().exists(k)).count());
      String other = w.id("r_rejeu_" + size);
      out.set(
          label + " rejoué (autre casse)",
          post(
              w,
              RELEASE,
              w.secret(),
              json(
                  java.util.Map.of(
                      "eventId",
                      event.toUpperCase(java.util.Locale.ROOT),
                      "keys",
                      List.of(other)))));
      out.put(label + " rejoué : objet conservé", w.store().exists(other));
    }
    String danger = w.id("r_danger");
    out.set(
        "release clés dangereuses",
        post(
            w,
            RELEASE,
            w.secret(),
            json(
                java.util.Map.of(
                    "eventId",
                    event(++n),
                    "keys",
                    List.of(danger, "../x", "/etc/x", "a/./b", "../x")))));
    out.put("release clés dangereuses : restant", w.store().exists(danger));

    String id = "\"eventId\":\"6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706\"";
    String keys = "\"keys\":[\"2026/12/0123456789abcdef0123456789abcdef.png\"]";
    List<String> invalid =
        new ArrayList<>(
            List.of(
                "",
                "{}",
                "[]",
                "{",
                "null",
                "{" + id + "," + keys + ",\"extra\":1}",
                "{" + keys + "}",
                "{" + id + "}",
                "{\"eventId\":null," + keys + "}",
                "{\"eventId\":1," + keys + "}",
                "{\"eventId\":\"pas-un-uuid\"," + keys + "}",
                "{\"eventId\":\"6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706\\n\"," + keys + "}",
                "{" + id + ",\"keys\":null}",
                "{" + id + ",\"keys\":{}}",
                "{" + id + ",\"keys\":[]}",
                "{" + id + ",\"keys\":[1]}",
                "{" + id + ",\"keys\":[\"\"]}",
                "{" + id + ",\"keys\":[\"" + "a".repeat(256) + "\"]}"));
    invalid.add(
        "{"
            + id
            + ",\"keys\":"
            + json(IntStream.range(0, 5001).mapToObj(i -> "k" + i).toList())
            + "}");
    for (int i = 0; i < invalid.size(); i++) {
      out.set("release invalide " + i, post(w, RELEASE, w.secret(), invalid.get(i)));
    }
  }

  private static void thumbnails(AttachmentWorld w, ObjectNode out) throws SQLException {
    for (String name : THUMBNAILS) {
      String id = w.id("t_" + name);
      String path = "/internal/attachments/" + id + "/thumbnail";
      String label = "miniature " + name;
      for (String call : List.of("", " (second appel)")) {
        ObjectNode reply = post(w, path, w.secret(), null);
        String stored =
            w.rows("SELECT thumb_key FROM taskora.attachment WHERE id = " + id).getFirst()[0];
        var body = reply.get("body");
        if (body != null && body.hasNonNull("thumbKey")) {
          String key = body.get("thumbKey").asString();
          out.put(label + call + " | ligne à jour", key.equals(stored));
          if (w.store().exists(key)) {
            out.put(label + call + " | dimensions", w.dimensions(key));
          }
          // La clé générée porte un aléa ; la clé déjà enregistrée reste comparée telle quelle.
          if (!"connue".equals(name)) {
            ((ObjectNode) body).put("thumbKey", AttachmentWorld.hexless(key));
          }
        } else {
          out.put(label + call + " | ligne", stored);
        }
        out.set(label + call, reply);
      }
    }
    for (String id : List.of("999999999", "0", "2147483647", "2147483648")) {
      out.set(
          "miniature inconnue " + id,
          post(w, "/internal/attachments/" + id + "/thumbnail", w.secret(), null));
    }
  }
}
