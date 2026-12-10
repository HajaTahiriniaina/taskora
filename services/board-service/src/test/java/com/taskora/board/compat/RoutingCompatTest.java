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
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * SC-BOARD-022 — routage par tranche via nginx : avec {@code BOARD_ROUTING_MARKER=on}, les routes
 * de T1 portent {@code X-Taskora-Backend: board} si et seulement si {@code BOARD_T1_UPSTREAM} vise
 * board-service ({@code -Dcompat.board.t1=board|api}) ; les routes « toujours Symfony » et celles
 * de T2–T5 ne le portent jamais tant que leur tranche n'est pas basculée. Les trois routes de T5
 * ({@code DELETE /api/trash/{cards,lists,boards}/{id}}) sont dans {@link #t5Routes()} (ordre de
 * travail T5 §3.1) : « toujours Symfony » ne les liste plus, ni les voisines de T2 et de T3.
 */
@Tag("compat")
class RoutingCompatTest {
  private static final String MARKER = "X-Taskora-Backend";
  private static final boolean T1_ON_BOARD =
      "board".equals(System.getProperty("compat.board.t1", "api"));

  /** T2 sur board-service : seulement avec -Dcompat.t2.enabled=true et -Dcompat.board.t2=board. */
  private static final boolean T2_ON_BOARD =
      Boolean.getBoolean("compat.t2.enabled") && T2Compat.t2OnBoard();

  /**
   * T3 sur board-service : seulement avec -Dcompat.t3.enabled=true et -Dcompat.board.t3=board
   * (défaut {@code api}, demande CI B9).
   */
  private static final boolean T3_ON_BOARD =
      Boolean.getBoolean("compat.t3.enabled")
          && "board".equals(System.getProperty("compat.board.t3", "api"));

  /**
   * T4 sur board-service : seulement avec -Dcompat.t4.enabled=true et -Dcompat.board.t4=board
   * (défaut {@code api}, demande CI B10).
   */
  private static final boolean T4_ON_BOARD =
      Boolean.getBoolean("compat.t4.enabled")
          && "board".equals(System.getProperty("compat.board.t4", "api"));

  /**
   * T5 sur board-service : seulement avec -Dcompat.t5.enabled=true et -Dcompat.board.t5=board
   * (défaut {@code api}, demande CI B11).
   */
  private static final boolean T5_ON_BOARD =
      Boolean.getBoolean("compat.t5.enabled")
          && "board".equals(System.getProperty("compat.board.t5", "api"));

  static Account alice;
  static int board;

  @BeforeAll
  static void account() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Routage");
    board =
        CompatStack.json(
                CompatStack.send(
                    CompatStack.SYMFONY, alice, "POST", "/api/boards", "{\"title\":\"Routage\"}"))
            .get("id")
            .asInt();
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
      "SC-BOARD-022 — routes T1 (identifiants numériques ou non) → board-service si T1 basculée, sinon Symfony")
  void t1Routes() {
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/boards"},
            new String[] {"GET", "/api/boards/" + board},
            new String[] {"GET", "/api/boards/abc"},
            new String[] {"POST", "/api/boards/" + board + "/favorite"},
            new String[] {"DELETE", "/api/boards/" + board + "/invitations/999999"},
            new String[] {"PATCH", "/api/boards/" + board + "/members/999999"},
            new String[] {"GET", "/api/trash/boards"},
            new String[] {"POST", "/api/trash/boards/999999/restore"})) {
      Response resp = via(r[0], r[1]);
      assertThat(resp.getHeader(MARKER))
          .as("%s %s", r[0], r[1])
          .isEqualTo(T1_ON_BOARD ? "board" : null);
    }
  }

  @Test
  @DisplayName(
      "SC-BOARD-022 — routes jamais servies par board-service en phase 3 et routes T2–T5 : toujours Symfony")
  void alwaysSymfony() {
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/cards/999999/attachments"},
            new String[] {"GET", "/api/boards/" + board + "/trello-files"},
            new String[] {"GET", "/api/notifications"},
            new String[] {"GET", "/api/health"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER)).as("%s %s", r[0], r[1]).isNull();
    }
    // Lot D (T2) : ces trois routes sont celles de T2. Elles restent sur Symfony tant que T2 n'est
    // pas basculée (attendu inchangé, identique à l'ancien) ; avec T2 sur board-service (passe 2 de
    // board-compat, -Dcompat.t2.enabled=true -Dcompat.board.t2=board) l'attendu est « board ».
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/boards/" + board + "/archived"},
            new String[] {"GET", "/api/lists/999999/cards"},
            new String[] {"GET", "/api/cards/999999"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s", r[0], r[1])
          .isEqualTo(T2_ON_BOARD ? "board" : null);
    }
  }

  // ====================================================================== T2 (lot D)

  /**
   * Routes de T2 : expressions de board-migration.md §5.2 (identifiants capturés par {@code
   * [^/]+}).
   */
  private static List<String[]> t2RouteTable() {
    return List.of(
        new String[] {"POST", "/api/boards/" + board + "/lists"},
        new String[] {"POST", "/api/boards/" + board + "/lists/reorder"},
        new String[] {"GET", "/api/boards/" + board + "/cards"},
        new String[] {"GET", "/api/boards/" + board + "/archived"},
        new String[] {"GET", "/api/boards/" + board + "/archived-lists"},
        new String[] {"GET", "/api/boards/" + board + "/trash"},
        new String[] {"PATCH", "/api/lists/999999"},
        new String[] {"DELETE", "/api/lists/999999"},
        new String[] {"POST", "/api/lists/999999/archive"},
        new String[] {"POST", "/api/lists/999999/restore"},
        new String[] {"GET", "/api/lists/999999/cards"},
        new String[] {"POST", "/api/lists/999999/cards"},
        new String[] {"GET", "/api/cards/999999"},
        new String[] {"PATCH", "/api/cards/999999"},
        new String[] {"DELETE", "/api/cards/999999"},
        new String[] {"POST", "/api/cards/999999/move"},
        new String[] {"POST", "/api/cards/999999/archive"},
        new String[] {"POST", "/api/cards/999999/restore"},
        new String[] {"POST", "/api/cards/999999/assignees"},
        new String[] {"GET", "/api/cards/999999/activity"},
        new String[] {"POST", "/api/trash/cards/999999/restore"},
        new String[] {"POST", "/api/trash/lists/999999/restore"},
        // Identifiants non numériques : suivent la tranche (E12 une fois basculée)
        new String[] {"GET", "/api/boards/abc/lists"},
        new String[] {"POST", "/api/boards/abc/lists/reorder"},
        new String[] {"GET", "/api/boards/abc/cards"},
        new String[] {"GET", "/api/boards/abc/archived"},
        new String[] {"GET", "/api/boards/abc/archived-lists"},
        new String[] {"GET", "/api/boards/abc/trash"},
        new String[] {"PATCH", "/api/lists/abc"},
        new String[] {"POST", "/api/lists/abc/archive"},
        new String[] {"GET", "/api/lists/abc/cards"},
        new String[] {"GET", "/api/cards/abc"},
        new String[] {"POST", "/api/cards/abc/move"},
        new String[] {"GET", "/api/cards/abc/activity"},
        new String[] {"POST", "/api/trash/cards/abc/restore"},
        new String[] {"POST", "/api/trash/lists/abc/restore"});
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T2) — routes T2 (identifiants numériques ou non) → board-service si T2 basculée (-Dcompat.board.t2=board), sinon Symfony ; T1 inchangée")
  void t2Routes() {
    String expected = T2_ON_BOARD ? "board" : null;
    for (String[] r : t2RouteTable()) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T2 sur %s)", r[0], r[1], T2Compat.t2Upstream())
          .isEqualTo(expected);
    }
    // La tranche T1 garde son propre amont, quelle que soit la passe de T2.
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/boards"},
            new String[] {"GET", "/api/boards/" + board},
            new String[] {"POST", "/api/boards/" + board + "/favorite"},
            new String[] {"GET", "/api/trash/boards"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("T1 : %s %s", r[0], r[1])
          .isEqualTo(T1_ON_BOARD ? "board" : null);
    }
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T2) — voisins de T2 : pièces jointes, /api/attachments/**, trello-files, téléversements, import, T3 à T5 non basculées et chemins presque identiques restent sur Symfony, quelle que soit la passe")
  void t2NeighboursStaySymfony() {
    for (String[] r :
        List.of(
            // « toujours Symfony »
            new String[] {"GET", "/api/cards/999999/attachments"},
            new String[] {"POST", "/api/cards/999999/attachments"},
            new String[] {"GET", "/api/cards/abc/attachments"},
            new String[] {"PATCH", "/api/attachments/999999"},
            new String[] {"DELETE", "/api/attachments/999999"},
            new String[] {"GET", "/api/attachments/999999/content"},
            new String[] {"GET", "/api/attachments/999999/preview"},
            new String[] {"GET", "/api/attachments/abc/content"},
            new String[] {"GET", "/api/boards/" + board + "/trello-files"},
            new String[] {"POST", "/api/boards/" + board + "/trello-files/transfer"},
            new String[] {"POST", "/api/boards/" + board + "/trello-files/retry"},
            new String[] {"DELETE", "/api/boards/" + board + "/trello-files"},
            new String[] {"GET", "/api/boards/abc/trello-files"},
            new String[] {"POST", "/api/uploads"},
            new String[] {"GET", "/uploads/abc"},
            new String[] {"POST", "/api/import/trello"},
            new String[] {"GET", "/api/notifications"},
            new String[] {"GET", "/api/health"},
            // (les routes de T3 sont dans #t3Routes, celles de T4 dans #t4Routes, celles de T5
            // dans #t5Routes)
            // Chemins qu'aucune expression de T2 ne doit capturer
            new String[] {"GET", "/api/cards/999999/unknown"},
            new String[] {"GET", "/api/cards/999999/move/extra"},
            new String[] {"GET", "/api/lists/999999/cards/extra"},
            new String[] {"GET", "/api/boards/" + board + "/lists/extra"},
            new String[] {"GET", "/api/boards/" + board + "/cards/extra"},
            new String[] {"POST", "/api/trash/cards/999999/restore/extra"},
            new String[] {"POST", "/api/trash/other/999999/restore"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T2 sur %s)", r[0], r[1], T2Compat.t2Upstream())
          .isNull();
    }
  }

  // ====================================================================== T3 (B-ADR-15)

  @Test
  @EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T3) — les 10 routes T3 → board-service si T3 basculée (-Dcompat.board.t3=board),"
          + " sinon Symfony")
  void t3Routes() {
    String expected = T3_ON_BOARD ? "board" : null;
    for (String[] r :
        List.of(
            new String[] {"POST", "/api/boards/" + board + "/labels"},
            new String[] {"PATCH", "/api/labels/999999"},
            new String[] {"DELETE", "/api/labels/999999"},
            new String[] {"POST", "/api/boards/" + board + "/custom-fields"},
            new String[] {"PATCH", "/api/custom-fields/999999"},
            new String[] {"DELETE", "/api/custom-fields/999999"},
            new String[] {"PUT", "/api/cards/999999/custom-fields/1"},
            new String[] {"POST", "/api/cards/999999/checklist"},
            new String[] {"PATCH", "/api/checklist/999999"},
            new String[] {"DELETE", "/api/checklist/999999"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T3 sur %s)", r[0], r[1], System.getProperty("compat.board.t3", "api"))
          .isEqualTo(expected);
    }
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T3) — routes T3 à identifiant non numérique (fieldId compris) : suivent la"
          + " tranche (E12 une fois basculée) ; T1 et T2 gardent leur amont")
  void t3RoutesWithNonNumericIds() {
    String expected = T3_ON_BOARD ? "board" : null;
    for (String[] r :
        List.of(
            new String[] {"POST", "/api/boards/abc/labels"},
            new String[] {"PATCH", "/api/labels/abc"},
            new String[] {"DELETE", "/api/labels/abc"},
            new String[] {"POST", "/api/boards/abc/custom-fields"},
            new String[] {"PATCH", "/api/custom-fields/abc"},
            new String[] {"DELETE", "/api/custom-fields/abc"},
            new String[] {"PUT", "/api/cards/abc/custom-fields/1"},
            new String[] {"PUT", "/api/cards/999999/custom-fields/abc"},
            new String[] {"POST", "/api/cards/abc/checklist"},
            new String[] {"PATCH", "/api/checklist/abc"},
            new String[] {"DELETE", "/api/checklist/abc"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T3 sur %s)", r[0], r[1], System.getProperty("compat.board.t3", "api"))
          .isEqualTo(expected);
    }
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/boards/" + board},
            new String[] {"GET", "/api/trash/boards"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("T1 : %s %s", r[0], r[1])
          .isEqualTo(T1_ON_BOARD ? "board" : null);
    }
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/cards/999999"},
            new String[] {"GET", "/api/lists/999999/cards"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("T2 : %s %s", r[0], r[1])
          .isEqualTo(T2_ON_BOARD ? "board" : null);
    }
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t3.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T3) — voisins de T3 : commentaires, pièces jointes, T5, GET sur les routes"
          + " d'écriture T3 et chemins presque identiques restent sur Symfony, quelle que soit la"
          + " passe")
  void t3NeighboursStaySymfony() {
    for (String[] r :
        List.of(
            // « toujours Symfony » (les routes T4 sont dans #t4Routes, celles de T5 dans #t5Routes)
            new String[] {"GET", "/api/cards/999999/attachments"},
            new String[] {"POST", "/api/cards/999999/attachments"},
            new String[] {"PATCH", "/api/attachments/999999"},
            new String[] {"GET", "/api/attachments/999999/content"},
            // Chemins qu'aucune expression de T3 ne doit capturer
            new String[] {"GET", "/api/labels/999999/extra"},
            new String[] {"PATCH", "/api/labels/999999/extra"},
            new String[] {"PATCH", "/api/custom-fields/999999/extra"},
            new String[] {"PUT", "/api/cards/999999/custom-fields/1/extra"},
            new String[] {"PUT", "/api/cards/999999/custom-fields"},
            new String[] {"POST", "/api/cards/999999/checklist/extra"},
            new String[] {"PATCH", "/api/checklist/999999/extra"},
            new String[] {"POST", "/api/boards/" + board + "/labels/extra"},
            new String[] {"POST", "/api/boards/" + board + "/custom-fields/extra"},
            new String[] {"PATCH", "/api/checklists/999999"},
            new String[] {"PATCH", "/api/label/999999"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T3 sur %s)", r[0], r[1], System.getProperty("compat.board.t3", "api"))
          .isNull();
    }
  }

  // ====================================================================== T4 (B-ADR-16)

  @Test
  @EnabledIfSystemProperty(named = "compat.t4.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T4) — les 2 routes T4 → board-service si T4 basculée (-Dcompat.board.t4=board),"
          + " sinon Symfony")
  void t4Routes() {
    String expected = T4_ON_BOARD ? "board" : null;
    for (String[] r :
        List.of(
            new String[] {"POST", "/api/cards/999999/comments"},
            new String[] {"DELETE", "/api/comments/999999"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T4 sur %s)", r[0], r[1], System.getProperty("compat.board.t4", "api"))
          .isEqualTo(expected);
    }
  }

  // ====================================================================== T5 (B-ADR-17)

  @Test
  @EnabledIfSystemProperty(named = "compat.t5.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T5) — les 3 routes DELETE /api/trash/{cards,lists,boards}/{id}, identifiants"
          + " numériques ou non → board-service si T5 basculée (-Dcompat.board.t5=board), sinon"
          + " Symfony")
  void t5Routes() {
    String expected = T5_ON_BOARD ? "board" : null;
    for (String[] r :
        List.of(
            new String[] {"DELETE", "/api/trash/cards/999999"},
            new String[] {"DELETE", "/api/trash/lists/999999"},
            new String[] {"DELETE", "/api/trash/boards/999999"},
            new String[] {"DELETE", "/api/trash/cards/abc"},
            new String[] {"DELETE", "/api/trash/lists/abc"},
            new String[] {"DELETE", "/api/trash/boards/abc"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T5 sur %s)", r[0], r[1], System.getProperty("compat.board.t5", "api"))
          .isEqualTo(expected);
    }
  }

  @Test
  @EnabledIfSystemProperty(named = "compat.t5.enabled", matches = "true")
  @DisplayName(
      "SC-BOARD-022 (T5) — voisines de T5 sur leur propre tranche : restauration de carte et de"
          + " liste → T2, restauration de tableau et corbeille des tableaux → T1 ; pièces jointes,"
          + " téléversements et /uploads/** → Symfony, quelle que soit la passe")
  void t5NeighboursStayOnTheirTranche() {
    for (String[] r :
        List.of(
            new String[] {"POST", "/api/trash/cards/999999/restore"},
            new String[] {"POST", "/api/trash/lists/999999/restore"},
            new String[] {"POST", "/api/trash/cards/abc/restore"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("T2 : %s %s (T5 sur %s)", r[0], r[1], System.getProperty("compat.board.t5", "api"))
          .isEqualTo(T2_ON_BOARD ? "board" : null);
    }
    for (String[] r :
        List.of(
            new String[] {"POST", "/api/trash/boards/999999/restore"},
            new String[] {"GET", "/api/trash/boards"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("T1 : %s %s (T5 sur %s)", r[0], r[1], System.getProperty("compat.board.t5", "api"))
          .isEqualTo(T1_ON_BOARD ? "board" : null);
    }
    for (String[] r :
        List.of(
            new String[] {"GET", "/api/cards/999999/attachments"},
            new String[] {"DELETE", "/api/attachments/999999"},
            new String[] {"GET", "/api/attachments/999999/content"},
            new String[] {"POST", "/api/uploads"},
            new String[] {"GET", "/uploads/2026/12/0123456789abcdef0123456789abcdef.png"},
            new String[] {"DELETE", "/api/trash/other/999999"})) {
      assertThat(via(r[0], r[1]).getHeader(MARKER))
          .as("%s %s (T5 sur %s)", r[0], r[1], System.getProperty("compat.board.t5", "api"))
          .isNull();
    }
  }
}
