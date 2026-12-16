package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Outillage commun des passes de compatibilité de T3 (aperçus PDF). */
final class T3Compat {
  private static final Pattern PAGE = Pattern.compile("/Type\\s*/Page(?![a-zA-Z])");

  private T3Compat() {}

  static byte[] corpus(String name) {
    try {
      return Files.readAllBytes(com.taskora.attachment.support.PhpOracle.corpus(name));
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  static String path(long id) {
    return "/api/attachments/" + id + "/preview";
  }

  static Response preview(String base, Account who, long id) {
    return as(base, who).header("Host", T1MirrorSeed.HOST).get(path(id));
  }

  /** Téléverse sur une carte ; rend l'identifiant. */
  static long upload(String base, Account who, int card, String name, byte[] bytes) {
    Response r =
        as(base, who)
            .header("Host", T1MirrorSeed.HOST)
            .multiPart("file", name, bytes, "application/octet-stream")
            .post("/api/cards/" + card + "/attachments");
    assertThat(r.statusCode()).as("%s : %s", base, r.asString()).isEqualTo(201);
    return AttachmentCompatStack.json(r).get("id").asLong();
  }

  /** URL d'aperçu d'une réponse 200. */
  static String url(Response r) {
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    JsonNode json = AttachmentCompatStack.json(r);
    String url = json.get("url").asString();
    assertThat(url).matches("^/uploads/\\d{4}/\\d{2}/[a-f0-9]{32}/apercu\\.pdf$");
    return url;
  }

  /** Nombre d'objets page visibles dans le PDF. */
  static long pages(byte[] pdf) {
    return PAGE.matcher(new String(pdf, StandardCharsets.ISO_8859_1)).results().count();
  }
}
