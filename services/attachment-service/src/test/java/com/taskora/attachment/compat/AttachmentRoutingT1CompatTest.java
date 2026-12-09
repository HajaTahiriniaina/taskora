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
 * SC-ATTACH-018 (T1) — routage de la tranche : avec {@code ATTACHMENT_T1_UPSTREAM=attachment:8080},
 * exactement {@code GET|HEAD /uploads/<clé>} et {@code GET|HEAD /api/attachments/{id}/content}
 * portent {@code X-Taskora-Backend: attachment} ; les voisins (liste, téléversement, renommage,
 * suppression, aperçu, {@code /api/uploads}, {@code /content/} avec barre finale, autres méthodes
 * de {@code /content}) restent sur Symfony. La non-régression de board et d'identity est vérifiée
 * par {@code AttachmentRoutingCompatTest#boardAndIdentityUnchanged} (T0, inchangé).
 */
@Tag("compat")
class AttachmentRoutingT1CompatTest {
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef/absent.pdf";
  static Account alice;
  static int card;

  @BeforeAll
  static void account() {
    alice = AttachmentCompatStack.register("Alice Routage T1");
    card = AttachmentCompatStack.card(alice);
  }

  private static Response via(String method, String path) {
    return as(WEB, alice).header("Host", T1MirrorSeed.HOST).request(method, path);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-018 — t1Routes : GET et HEAD de /uploads/<clé> et de /content servis par attachment")
  void t1Routes() {
    for (String[] r :
        new String[][] {
          {"GET", "/uploads/" + KEY},
          {"HEAD", "/uploads/" + KEY},
          {"GET", "/api/attachments/999999/content"},
          {"HEAD", "/api/attachments/999999/content"},
          {"GET", "/uploads/2026%2F12%2F0123456789abcdef0123456789abcdef%2Fx.pdf"}
        }) {
      assertThat(via(r[0], r[1]).getHeader(MARKER)).as("%s %s", r[0], r[1]).isEqualTo("attachment");
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-018 — t1NeighboursStaySymfony : liste, téléversement, renommage, suppression, aperçu,"
          + " /api/uploads et /content/ restent sur Symfony")
  void t1NeighboursStaySymfony() {
    List<String[]> neighbours =
        List.of(
            new String[] {"GET", "/api/cards/" + card + "/attachments"},
            new String[] {"POST", "/api/cards/" + card + "/attachments"},
            new String[] {"PATCH", "/api/attachments/999999"},
            new String[] {"DELETE", "/api/attachments/999999"},
            new String[] {"GET", "/api/attachments/999999/preview"},
            new String[] {"POST", "/api/uploads"},
            new String[] {"GET", "/api/attachments/999999/content/"},
            new String[] {"POST", "/api/attachments/999999/content"});
    for (String[] r : neighbours) {
      Response resp = via(r[0], r[1]);
      assertThat(resp.getHeader(MARKER)).as("%s %s", r[0], r[1]).isNotEqualTo("attachment");
      assertThat(resp.statusCode()).as("%s %s", r[0], r[1]).isNotEqualTo(502);
    }
  }
}
