package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.MARKER;
import static com.taskora.attachment.compat.AttachmentCompatStack.WEB;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-050 (critique) — routage de T2 par nginx : avec {@code ATTACHMENT_T2_UPSTREAM=
 * attachment:8080} (puis {@code api:80} au retour, {@code taskora-upstream set}, sans recréer
 * {@code web}), les 5 opérations (toutes méthodes sur les 3 chemins) portent {@code
 * X-Taskora-Backend: attachment} ; restent inchangés : {@code /content} (T1), {@code /preview}
 * (T3), {@code /uploads/**} (T1), {@code /api/boards/{id}/trello-files/**}, {@code /api/cards/{id}}
 * et {@code /api/cards/{id}/comments} (board). Un corps de 104 Mio passe nginx, 106 Mio → 413. La
 * passe est pilotée par la propriété {@code compat.t2.upstream} ({@code attachment} ou {@code
 * symfony}), fixée par le job ({@code taskora-upstream show} la confirme).
 */
@Tag("compat")
class AttachmentRoutingT2CompatTest {
  private static final String UPSTREAM = System.getProperty("compat.t2.upstream", "attachment");
  private static Account alice;
  private static int card;

  @BeforeAll
  static void account() {
    alice = AttachmentCompatStack.register("Alice Routage T2");
    card = AttachmentCompatStack.card(alice);
  }

  private static Response via(String method, String path) {
    return as(WEB, alice).header("Host", T1MirrorSeed.HOST).request(method, path);
  }

  private static boolean servedByT2Upstream(Response r) {
    return "attachment".equals(UPSTREAM)
        ? "attachment".equals(r.getHeader(MARKER))
        : !"attachment".equals(r.getHeader(MARKER));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-050 — t2Routes : toutes méthodes de /api/cards/{id}/attachments, /api/attachments/{id} et /api/uploads suivent"
          + " l'amont de T2 (attachment:8080 ou api:80)")
  void t2Routes() {
    List<String> paths =
        List.of("/api/cards/" + card + "/attachments", "/api/attachments/999999", "/api/uploads");
    for (String path : paths) {
      for (String method : List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")) {
        Response r = via(method, path);
        assertThat(servedByT2Upstream(r))
            .as("%s %s : %s=%s", method, path, MARKER, r.getHeader(MARKER))
            .isTrue();
        assertThat(r.statusCode()).as("%s %s", method, path).isNotEqualTo(502);
      }
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-050 — les voisins ne suivent pas T2 : /content et /uploads/** (T1), /preview (T3), trello-files, /api/cards/{id} et"
          + " /comments (board) gardent leur amont")
  void neighboursKeepTheirUpstream() {
    List<String[]> neighbours =
        List.of(
            new String[] {"GET", "/api/attachments/999999/content"},
            new String[] {"HEAD", "/api/attachments/999999/content"},
            new String[] {"GET", "/uploads/2026/12/0123456789abcdef0123456789abcdef/absent.pdf"},
            new String[] {"GET", "/api/attachments/999999/preview"},
            new String[] {"GET", "/api/boards/1/trello-files/x"},
            new String[] {"GET", "/api/cards/" + card},
            new String[] {"GET", "/api/cards/" + card + "/comments"});
    for (String[] n : neighbours) {
      Response r = via(n[0], n[1]);
      assertThat(r.statusCode()).as("%s %s", n[0], n[1]).isNotEqualTo(502);
      if ("attachment".equals(UPSTREAM)) {
        boolean t1 = n[1].endsWith("/content") || n[1].startsWith("/uploads/");
        if (!t1) {
          assertThat(r.getHeader(MARKER)).as("%s %s", n[0], n[1]).isNotEqualTo("attachment");
        }
      }
    }
  }

  /**
   * {@code POST /api/uploads} multipart d'un fichier de {@code mib} Mio, avec {@code Expect:
   * 100-continue}.
   */
  private static int statusOfUpload(int mib) throws Exception {
    Path body = Files.createTempFile("att-t2-routage-", ".bin");
    try {
      String boundary = "----routage";
      byte[] head =
          ("--"
                  + boundary
                  + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"gros.bin\"\r\n"
                  + "Content-Type: application/octet-stream\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII);
      byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
      byte[] chunk = new byte[1 << 20];
      try (OutputStream out = Files.newOutputStream(body)) {
        out.write(head);
        for (int i = 0; i < mib - 1; i++) {
          out.write(chunk);
        }
        out.write(new byte[(1 << 20) - head.length - tail.length]);
        out.write(tail);
      }
      HttpRequest request =
          HttpRequest.newBuilder(URI.create(WEB + "/api/uploads"))
              .version(HttpClient.Version.HTTP_1_1)
              .expectContinue(true)
              .timeout(Duration.ofMinutes(5))
              .header("Authorization", "Bearer " + alice.token())
              .header("Content-Type", "multipart/form-data; boundary=" + boundary)
              .POST(HttpRequest.BodyPublishers.ofFile(body))
              .build();
      return HttpClient.newHttpClient()
          .send(request, HttpResponse.BodyHandlers.discarding())
          .statusCode();
    } finally {
      Files.deleteIfExists(body);
    }
  }

  @Test
  @Tag("volume")
  @DisplayName(
      "SC-ATTACH-050 — corps de 104 Mio accepté par nginx (201 de l'amont), 106 Mio refusé en 413 par nginx")
  void bodyLimits() throws Exception {
    assertThat(statusOfUpload(104)).as("104 Mio").isNotEqualTo(413).isIn(201, 400);
    assertThat(statusOfUpload(106)).as("106 Mio").isEqualTo(413);
  }
}
