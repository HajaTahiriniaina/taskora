package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.CLAIM;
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
 * SC-ATTACH-018 (critique) — aucune route basculée en T0 : avec {@code
 * ATTACHMENT_ROUTING_MARKER=on} sur attachment-service, aucune des 9 opérations publiques (dont
 * {@code HEAD /uploads/<clé>}) ni des 3 internes (écoute 8088) ne porte {@code X-Taskora-Backend:
 * attachment} ; les tranches de board et d'identity gardent leur amont. Exécuté par Manuel sur
 * {@code taskora-att-t0-compat} (les vérifications de {@code taskora-upstream} sont faites dans le
 * job, AT3 point 6).
 */
@Tag("compat")
class AttachmentRoutingCompatTest {
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef/absent.pdf";
  static Account alice;
  static int card;

  @BeforeAll
  static void account() {
    alice = AttachmentCompatStack.register("Alice Routage PJ");
    card = AttachmentCompatStack.card(alice);
  }

  private static Response via(String base, String method, String path) {
    return as(base, alice).request(method, path);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-018 — t0AllOnSymfony : 9 opérations publiques, HEAD /uploads et 3 internes (8088)"
          + " sans marqueur attachment, limites comprises")
  void t0AllOnSymfony() {
    List<String[]> publicRoutes =
        List.of(
            new String[] {"GET", "/api/cards/" + card + "/attachments"},
            new String[] {"POST", "/api/cards/" + card + "/attachments"},
            new String[] {"PATCH", "/api/attachments/999999"},
            new String[] {"DELETE", "/api/attachments/999999"},
            new String[] {"GET", "/api/attachments/999999/content"},
            new String[] {"GET", "/api/attachments/999999/preview"},
            new String[] {"POST", "/api/uploads"},
            new String[] {"GET", "/uploads/" + KEY},
            new String[] {"HEAD", "/uploads/" + KEY},
            new String[] {"GET", "/api/attachments/abc/content"},
            new String[] {"GET", "/uploads/2026%2F12%2F0123456789abcdef0123456789abcdef%2Fx.pdf"},
            new String[] {"GET", "/uploads/"});
    for (String[] r : publicRoutes) {
      Response resp = via(WEB, r[0], r[1]);
      assertThat(resp.getHeader(MARKER)).as("%s %s", r[0], r[1]).isNotEqualTo("attachment");
      assertThat(resp.statusCode()).as("%s %s", r[0], r[1]).isNotEqualTo(502);
    }
    for (String path :
        List.of(
            "/internal/attachments/999999/thumbnail",
            "/internal/storage/inspect",
            "/internal/storage/release")) {
      Response resp =
          as(CLAIM, null).contentType("application/json").body("{}").request("POST", path);
      assertThat(resp.getHeader(MARKER)).as("POST %s (8088)", path).isNotEqualTo("attachment");
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-018 — boardAndIdentityUnchanged : une sonde par tranche de board (T1 à T5) garde son"
          + " amont (compat.board.tN), identity jamais servi par attachment")
  void boardAndIdentityUnchanged() {
    String[][] board = {
      {"t1", "GET", "/api/boards"},
      {"t2", "GET", "/api/cards/999999"},
      {"t3", "GET", "/api/labels/999999"},
      {"t4", "GET", "/api/cards/999999/comments"},
      {"t5", "DELETE", "/api/trash/cards/999999"}
    };
    for (String[] p : board) {
      String upstream = System.getProperty("compat.board." + p[0], "api");
      Response resp = via(WEB, p[1], p[2]);
      assertThat(resp.getHeader(MARKER))
          .as("%s %s (board %s = %s)", p[1], p[2], p[0], upstream)
          .isEqualTo("board".equals(upstream) ? "board" : null);
    }
    for (String[] p : new String[][] {{"GET", "/api/auth/me"}, {"POST", "/api/auth/login"}}) {
      Response resp = as(WEB, alice).contentType("application/json").body("{}").request(p[0], p[1]);
      assertThat(resp.getHeader(MARKER)).as("%s %s", p[0], p[1]).isNotEqualTo("attachment");
      assertThat(resp.statusCode()).isLessThan(500);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-018 — attachment-service en direct (8084, marqueur on) : le marqueur est bien émis,"
          + " la preuve négative ci-dessus a donc un sens")
  void markerActiveOnDirectPort() {
    Response resp = as(AttachmentCompatStack.ATTACHMENT, null).get("/api/attachments/1/content");
    assertThat(resp.getHeader(MARKER)).isEqualTo("attachment");
  }
}
