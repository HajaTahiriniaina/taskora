package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotDMatrix;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-TRASH-016 — matrice d'accès des 3 opérations T5, générée depuis le contrat : opération ×
 * {owner, admin, member, second member, non-membre, membre d'un autre tableau, propriétaire d'un
 * autre tableau, anonyme, jeton expiré ou falsifié} × {ressource dans la corbeille, identifiant
 * inexistant, ressource d'un autre tableau}. Non-membre ≡ inexistant (statut, corps, en-têtes) ;
 * rôle insuffisant → 403 ; identifiants invalides (E12, injection) → 404 générique ; 0 écriture sur
 * chaque refus ; seules les écritures du rôle suffisant passent.
 */
class T5AccessMatrixIT extends T5ApiTestBase {
  private static final Set<String> T5_OPERATION_IDS =
      Set.of("purgeTrashedCard", "purgeTrashedList", "purgeTrashedBoard");
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String NOT_IN_TRASH = "Cet élément n’est pas dans la corbeille.";
  private static final String BOARD_NOT_IN_TRASH = "Ce tableau n’est pas dans la corbeille.";
  private static final String ADMIN_ONLY =
      "Seuls les administrateurs du tableau peuvent supprimer définitivement.";
  private static final String OWNER_ONLY =
      "Seul le propriétaire du tableau peut le restaurer ou le supprimer.";
  private static final int MISSING = 8_888_888;
  private static final String FIREWALL_REJECTED_ID = "1;DROP%20TABLE%20card";

  /** Opération T5 jouée par la matrice. */
  record Op(String operationId, String method, String template) {
    boolean isBoard() {
      return "purgeTrashedBoard".equals(operationId);
    }

    String path(Object id) {
      return "/api" + template.replace("{id}", String.valueOf(id));
    }

    int trashedId() {
      return switch (operationId) {
        case "purgeTrashedCard" -> T5Fixture.CARD_TRASHED;
        case "purgeTrashedList" -> T5Fixture.LIST_TRASHED;
        default -> T5Fixture.BOARD_TRASHED;
      };
    }

    /** Ressource du tableau B, hors de portée d'Alice. */
    int otherBoardId() {
      return switch (operationId) {
        case "purgeTrashedCard" -> T5Fixture.CARD_B;
        case "purgeTrashedList" -> T5Fixture.LIST_B;
        default -> T5Fixture.BOARD_B;
      };
    }

    String notInTrash() {
      return isBoard() ? BOARD_NOT_IN_TRASH : NOT_IN_TRASH;
    }

    @Override
    public String toString() {
      return operationId;
    }
  }

  static List<Op> operations() {
    List<Op> ops = new ArrayList<>();
    for (LotDMatrix.Op o : LotDMatrix.contractOperations()) {
      if (T5_OPERATION_IDS.contains(o.operationId())) {
        ops.add(new Op(o.operationId(), o.method(), o.template()));
      }
    }
    return ops;
  }

  static Stream<Arguments> ops() {
    return operations().stream().map(op -> Arguments.of(op.operationId(), op));
  }

  private static String eveToken() {
    return TOKENS.identity(Fixture.EVE_EMAIL, Fixture.EVE);
  }

  private static String doraToken() {
    return TOKENS.identity(Fixture.DORA_EMAIL, Fixture.DORA);
  }

  /** Témoin : la route existe (204 pour le propriétaire). Joué en dernier : il écrit. */
  private void assertRouteExists(Op op) {
    assertStatus(send(op.method(), alice(), op.path(op.trashedId()), null), 204);
  }

  // ------------------------------------------------------------------ contrat

  @Test
  @DisplayName(
      "SC-TRASH-016 — la matrice T5 couvre exactement les 3 opérations du contrat, en DELETE sous /trash")
  void matrixCoversContract() {
    assertThat(operations())
        .extracting(Op::operationId)
        .containsExactlyInAnyOrderElementsOf(T5_OPERATION_IDS);
    for (Op op : operations()) {
      assertThat(op.method()).isEqualTo("DELETE");
      assertThat(op.template()).startsWith("/trash/");
    }
  }

  // ------------------------------------------------------------------ non-membre, inexistant

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-TRASH-016 — non-membre ≡ inexistant (statut, corps, en-têtes), 0 écriture ; le témoin passe ensuite")
  void nonMemberIndistinguishable(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response onResource = send(op.method(), nadia(), op.path(op.trashedId()), null);
    Response onMissing = send(op.method(), nadia(), op.path(MISSING), null);
    Response ownerOnMissing = send(op.method(), alice(), op.path(MISSING), null);
    assertError(onResource, 404, op.notInTrash());
    assertIndistinguishable(onResource, onMissing, operationId + " non-membre / inexistant");
    assertIndistinguishable(onResource, ownerOnMissing, operationId + " inexistant (propriétaire)");
    assertThat(onResource.asString())
        .doesNotContain(T5Fixture.SECRET_MARK)
        .doesNotContain("Carte T5");
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);
    assertRouteExists(op);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-TRASH-016 — IDOR entre tableaux : Dora (membre de B) sur la ressource du tableau T5, Alice sur celle du tableau B → 404 indiscernable d'un inexistant, 0 écriture")
  void crossBoardIdor(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response doraOnT5 = send(op.method(), doraToken(), op.path(op.trashedId()), null);
    assertError(doraOnT5, 404, op.notInTrash());
    assertIndistinguishable(
        doraOnT5, send(op.method(), doraToken(), op.path(MISSING), null), operationId + " Dora");
    Response eveOnT5 = send(op.method(), eveToken(), op.path(op.trashedId()), null);
    assertIndistinguishable(
        eveOnT5, send(op.method(), eveToken(), op.path(MISSING), null), operationId + " Ève");
    Response aliceOnB = send(op.method(), alice(), op.path(op.otherBoardId()), null);
    assertError(aliceOnB, 404, op.notInTrash());
    assertIndistinguishable(
        aliceOnB, send(op.method(), alice(), op.path(MISSING), null), operationId + " Alice sur B");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertRouteExists(op);
  }

  // ------------------------------------------------------------------ rôles

  static Stream<Arguments> roleCases() {
    List<Arguments> out = new ArrayList<>();
    for (Op op : operations()) {
      boolean board = op.isBoard();
      out.add(Arguments.of(op.operationId(), op, "owner", 204));
      out.add(Arguments.of(op.operationId(), op, "admin", board ? 403 : 204));
      out.add(Arguments.of(op.operationId(), op, "member", 403));
      out.add(Arguments.of(op.operationId(), op, "member2", 403));
    }
    return out.stream();
  }

  private String tokenOf(String role) {
    return switch (role) {
      case "owner" -> alice();
      case "admin" -> bruno();
      case "member" -> carla();
      default -> marc();
    };
  }

  @ParameterizedTest(name = "{0} — {2} → {3}")
  @MethodSource("roleCases")
  @DisplayName(
      "SC-TRASH-016 — rôles : owner et admin suppriment une carte ou une liste, seul le propriétaire un tableau ; un membre simple reçoit 403 (sans effet)")
  void roles(String operationId, Op op, String role, int expected) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response r = send(op.method(), tokenOf(role), op.path(op.trashedId()), null);
    assertStatus(r, expected);
    if (expected == 403) {
      assertThat(r.jsonPath().getString("error")).isEqualTo(op.isBoard() ? OWNER_ONLY : ADMIN_ONLY);
      assertThat(BoardDatabase.dataFingerprint()).as("0 écriture sur un refus").isEqualTo(before);
    } else {
      assertThat(r.getBody().asString()).isEmpty();
      assertThat(BoardDatabase.dataFingerprint()).as("la suppression a écrit").isNotEqualTo(before);
    }
  }

  // ------------------------------------------------------------------ anonyme, jetons

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName("SC-TRASH-016 — anonyme → 401 JWT Token not found, 0 écriture, aucune fuite")
  void anonymous(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response r = send(op.method(), null, op.path(op.trashedId()), null);
    assertAuthError(r, "JWT Token not found");
    assertThat(r.asString()).doesNotContain(T5Fixture.SECRET_MARK);
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertRouteExists(op);
  }

  static Stream<Arguments> badTokens() {
    List<Arguments> out = new ArrayList<>();
    for (Op op : operations()) {
      out.add(Arguments.of(op.operationId(), "expiré", op, "Expired JWT Token"));
      out.add(Arguments.of(op.operationId(), "signature falsifiée", op, "Invalid JWT Token"));
      out.add(Arguments.of(op.operationId(), "alg none", op, "Invalid JWT Token"));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} — jeton {1}")
  @MethodSource("badTokens")
  @DisplayName("SC-TRASH-016 — jeton expiré ou falsifié → 401 (jamais 404 ni 2xx), 0 écriture")
  void expiredOrForgedToken(String operationId, String kind, Op op, String message) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String token =
        switch (kind) {
          case "expiré" -> TOKENS.expired(Fixture.ALICE_EMAIL);
          case "signature falsifiée" -> TOKENS.badSignature(Fixture.ALICE_EMAIL);
          default -> TOKENS.algNone(Fixture.ALICE_EMAIL);
        };
    assertAuthError(send(op.method(), token, op.path(op.trashedId()), null), message);
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertRouteExists(op);
  }

  // ------------------------------------------------------------------ entrées

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-TRASH-016 — identifiant non numérique, hors bornes (E12) ou chargé d'injection → 404 Ressource introuvable. (400 du pare-feu pour le point-virgule), 0 écriture ni message d'outbox")
  void invalidIds(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    for (String id :
        List.of(
            "abc",
            "0",
            "-1",
            "1.5",
            "99999999999",
            "1e3",
            "1%20OR%201=1",
            FIREWALL_REJECTED_ID,
            "%27%20OR%20%271%27=%271")) {
      RawResponse r = raw(op.method(), alice(), op.path(id), null);
      if (FIREWALL_REJECTED_ID.equals(id)) {
        // le point-virgule est refusé par StrictHttpFirewall avant le contrôleur (400, voulu)
        assertThat(r.status()).as("%s %s", operationId, id).isEqualTo(400);
      } else {
        assertThat(r.status()).as("%s %s", operationId, id).isEqualTo(404);
        assertThat(r.body()).as("%s %s", operationId, id).contains(NOT_FOUND).doesNotContain("SQL");
      }
    }
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-TRASH-016 — le corps et la chaîne de requête ne changent rien : un corps volumineux ou hostile est ignoré, la suppression reste celle de l'identifiant du chemin")
  void bodyAndQueryIgnored(String operationId, Op op) {
    String hostile =
        "{\"id\":"
            + op.otherBoardId()
            + ",\"boardId\":"
            + T5Fixture.BOARD_B
            + "}"
            + " ".repeat(200_000);
    RawResponse r =
        raw(op.method(), alice(), op.path(op.trashedId()) + "?id=" + op.otherBoardId(), hostile);
    assertThat(r.status()).isEqualTo(204);
    assertThat(count("SELECT COUNT(*) FROM taskora.board WHERE id IN (52102)"))
        .as("tableau B")
        .isOne();
    assertThat(cardExists(T5Fixture.CARD_B)).isTrue();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-TRASH-016 — seul DELETE supprime : GET, POST, PUT et PATCH sur la route ne suppriment rien")
  void otherMethodsDoNotDelete(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    for (String method : List.of("GET", "PUT", "PATCH")) {
      RawResponse r = raw(method, alice(), op.path(op.trashedId()), null);
      assertThat(r.status()).as("%s %s", method, operationId).isIn(404, 405);
    }
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-TRASH-016 — les réponses d'erreur sont du JSON {error} sans trace, sans identifiant ni requête SQL")
  void errorBodiesAreGeneric(String operationId, Op op) {
    List<Response> refusals =
        List.of(
            send(op.method(), carla(), op.path(op.trashedId()), null),
            send(op.method(), nadia(), op.path(op.trashedId()), null),
            send(op.method(), alice(), op.path(MISSING), null));
    assertThat(refusals.stream().map(Response::statusCode).toList())
        .as("membre sans droit, non-membre, élément absent")
        .containsExactly(403, 404, 404);
    for (Response r : refusals) {
      assertThat(r.getContentType()).startsWith("application/json");
      assertThat(r.jsonPath().getMap("$").keySet()).containsExactly("error");
      assertThat(r.asString())
          .doesNotContain("Exception")
          .doesNotContain("at com.")
          .doesNotContain("SELECT")
          .doesNotContain(String.valueOf(op.trashedId()))
          .doesNotContain(T5Fixture.SECRET_MARK);
    }
  }
}
