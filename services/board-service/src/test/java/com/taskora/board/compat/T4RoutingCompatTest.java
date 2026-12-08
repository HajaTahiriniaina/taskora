package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.WEB;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-BOARD-022 (T4) — routage des 2 routes T4 via nginx ({@code ^/api/cards/[^/]+/comments$},
 * {@code ^/api/comments/[^/]+$}, board-migration.md §5.2) : identifiants non numériques compris,
 * vers board-service seulement si {@code -Dcompat.t4.enabled=true} et {@code
 * -Dcompat.board.t4=board} ; voisines (pièces jointes, téléversements, fichiers, chemins plus
 * longs) jamais sur l'amont de T4 : Symfony, sauf {@code POST /api/cards/comments}, capturée par
 * l'expression T2 {@code ^/api/cards/[^/]+$} (frontend/nginx.conf) et donc sur l'amont de T2.
 * Complète {@code RoutingCompatTest#t4Routes} ; les attendus de T1–T3 restent dans {@code
 * RoutingCompatTest}, inchangés.
 */
@Tag("compat")
class T4RoutingCompatTest {
  private static final String MARKER = "X-Taskora-Backend";
  private static final boolean T4_ON_BOARD =
      Boolean.getBoolean("compat.t4.enabled")
          && "board".equals(System.getProperty("compat.board.t4", "api"));

  /** Même condition que {@code RoutingCompatTest} pour l'amont de T2. */
  private static final boolean T2_ON_BOARD =
      Boolean.getBoolean("compat.t2.enabled") && T2Compat.t2OnBoard();

  static Account alice;

  @BeforeAll
  static void account() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Routage T4");
  }

  private static Response via(String method, String path) {
    return given()
        .baseUri(WEB)
        .urlEncodingEnabled(false)
        .header("Authorization", "Bearer " + alice.token())
        .request(method, path);
  }

  @Test
  @DisplayName(
      "SC-BOARD-022 (T4) — routes T4 avec identifiants non numériques (E12) → même amont que les routes numériques")
  void t4RoutesNonNumericIds() {
    String expected = T4_ON_BOARD ? "board" : null;
    for (String[] r :
        List.of(
            new String[] {"POST", "/api/cards/abc/comments"},
            new String[] {"POST", "/api/cards/0/comments"},
            new String[] {"DELETE", "/api/comments/abc"},
            new String[] {"DELETE", "/api/comments/-1"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T4 sur %s)", r[0], r[1], System.getProperty("compat.board.t4", "api"))
          .isEqualTo(expected);
    }
  }

  @Test
  @DisplayName(
      "SC-BOARD-022 (T4) — voisines des routes T4 jamais sur l'amont T4 : pièces jointes, téléversements, /uploads/**, chemins plus longs → Symfony ; POST /api/cards/comments → amont T2 (^/api/cards/[^/]+$)")
  void t4NeighboursStaySymfony() {
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/cards/999999/attachments"},
            new String[] {"POST", "/api/cards/999999/attachments"},
            new String[] {"PATCH", "/api/attachments/999999"},
            new String[] {"DELETE", "/api/attachments/999999"},
            new String[] {"GET", "/api/attachments/999999/content"},
            new String[] {"POST", "/api/uploads"},
            new String[] {"GET", "/uploads/2026/12/0123456789abcdef0123456789abcdef.png"},
            new String[] {"POST", "/api/cards/999999/comments/extra"},
            new String[] {"DELETE", "/api/comments/999999/extra"},
            new String[] {"POST", "/api/cards/999999/comment"},
            new String[] {"DELETE", "/api/comment/999999"},
            new String[] {"DELETE", "/api/trash/cards/999999"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T4 sur %s)", r[0], r[1], System.getProperty("compat.board.t4", "api"))
          .isNull();
    }
    // Capturée par l'expression T2 ^/api/cards/[^/]+$ (« comments » pris pour un identifiant) :
    // suit l'amont de T2, jamais celui de T4.
    assertThat(via("POST", "/api/cards/comments").getHeader(MARKER))
        .as(
            "POST /api/cards/comments → amont T2 (T2 sur %s, T4 sur %s)",
            T2Compat.t2Upstream(), System.getProperty("compat.board.t4", "api"))
        .isEqualTo(T2_ON_BOARD ? "board" : null);
  }
}
