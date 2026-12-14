package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.DRIVER;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/** Lecture de {@code GET /uploads/<clé>} dans les deux pilotes (200 local, 302 S3). */
final class ServedUploads {
  private ServedUploads() {}

  /**
   * {@code Content-Disposition} servi par {@code base} : en-tête de la réponse en pilote local,
   * paramètre {@code response-content-disposition} de l'URL présignée en pilote S3. En pilote
   * local, Symfony est lu par {@code /index.php} : sans ce préfixe, FrankenPHP sert le fichier
   * lui-même, sans {@code Content-Disposition} (DV-10).
   */
  static String disposition(String base, String key) {
    String prefix = "local".equals(DRIVER) && SYMFONY.equals(base) ? "/index.php" : "";
    Response r = as(base, null).header("Host", T1MirrorSeed.HOST).get(prefix + "/uploads/" + key);
    if ("local".equals(DRIVER)) {
      assertThat(r.statusCode()).as("%s /uploads", base).isEqualTo(200);
      return r.getHeader("Content-Disposition");
    }
    assertThat(r.statusCode()).as("%s /uploads", base).isEqualTo(302);
    for (String pair : URI.create(r.getHeader("Location")).getRawQuery().split("&")) {
      int eq = pair.indexOf('=');
      if ("response-content-disposition".equals(pair.substring(0, eq))) {
        return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      }
    }
    throw new AssertionError("redirection sans response-content-disposition (" + base + ")");
  }
}
