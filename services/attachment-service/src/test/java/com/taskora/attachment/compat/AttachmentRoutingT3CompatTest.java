package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.MARKER;
import static com.taskora.attachment.compat.AttachmentCompatStack.WEB;
import static com.taskora.attachment.compat.AttachmentCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-059 (critique) — routage de T3 par nginx. Passe pilotée par {@code compat.t3.upstream}
 * ({@code attachment} ou {@code symfony}) ; T1 et T2 sont sur l'amont donné par {@code
 * compat.t2.upstream} ({@code attachment} par défaut).
 */
@Tag("compat")
class AttachmentRoutingT3CompatTest {
  private static final boolean T3 =
      "attachment".equals(System.getProperty("compat.t3.upstream", "attachment"));
  private static final boolean T1_T2 =
      "attachment".equals(System.getProperty("compat.t2.upstream", "attachment"));
  private static Account alice;
  private static int card;

  @BeforeAll
  static void account() {
    alice = AttachmentCompatStack.register("Alice Routage T3");
    card = AttachmentCompatStack.card(alice);
  }

  private static Response via(String method, String path) {
    return as(WEB, alice).header("Host", T1MirrorSeed.HOST).request(method, path);
  }

  private static boolean byAttachment(Response r) {
    return "attachment".equals(r.getHeader(MARKER));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-059 /api/attachments/{id}/preview suit ATTACHMENT_T3_UPSTREAM pour toutes les méthodes")
  void previewFollowsT3() {
    for (String method : List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")) {
      Response r = via(method, "/api/attachments/999999/preview");
      assertThat(r.statusCode()).as(method).isNotEqualTo(502);
      assertThat(byAttachment(r))
          .as("%s : %s=%s", method, MARKER, r.getHeader(MARKER))
          .isEqualTo(T3);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-059 /content, /uploads/** (T1) et les routes de T2 gardent leur amont, quel que soit celui de T3")
  void t1AndT2Unchanged() {
    List<String[]> routes =
        List.of(
            new String[] {"GET", "/api/attachments/999999/content"},
            new String[] {"GET", "/uploads/2026/12/0123456789abcdef0123456789abcdef/absent.pdf"},
            new String[] {"PATCH", "/api/attachments/999999"},
            new String[] {"DELETE", "/api/attachments/999999"},
            new String[] {"GET", "/api/cards/" + card + "/attachments"});
    for (String[] route : routes) {
      Response r = via(route[0], route[1]);
      assertThat(r.statusCode()).as(route[1]).isNotEqualTo(502);
      assertThat(byAttachment(r)).as("%s %s", route[0], route[1]).isEqualTo(T1_T2);
    }
  }

  @Test
  @DisplayName("SC-ATTACH-059 les routes de board ne passent jamais à attachment-service")
  void boardUnchanged() {
    for (String path : List.of("/api/cards/" + card, "/api/cards/" + card + "/comments")) {
      assertThat(byAttachment(via("GET", path))).as(path).isFalse();
    }
  }
}
