package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotDMatrix;
import com.taskora.board.support.OpenApiContracts;
import com.taskora.board.support.T2Actor;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-BOARD-021, SC-BOARD-006 (surchargé E1), SC-BOARD-010, SC-BOARD-034 — matrice générée depuis le
 * contrat : chaque opération T1 × {owner, admin, member, non-membre, anonyme} × {ressource d'Alice,
 * id inexistant} × {corps valide, invalide, non JSON}. Un non-membre reçoit exactement la réponse
 * d'une ressource inexistante (statut, corps, TOUS les en-têtes), sans aucune écriture ni message
 * d'outbox ; l'accès est contrôlé avant l'analyse du corps.
 *
 * <p>Tranche T2 (lot D) : mêmes garanties pour les 23 opérations T2 (SC-LIST-008, SC-CARD-030,
 * SC-ACTIVITY-007, SC-TRASH-009, surchargés E1 : 404), voir les méthodes {@code t2*} et {@link
 * LotDMatrix}. Les cas et attendus de T1 sont inchangés.
 */
class AccessMatrixIT extends ApiTestBase {

  /** Opération du contrat. */
  record Op(String method, String template, String operationId) {
    boolean hasBoardId() {
      return template.contains("{id}");
    }

    boolean isRestore() {
      return "restoreBoard".equals(operationId);
    }

    /** Chemin concret (/api…) pour un identifiant de tableau. */
    String path(int boardId) {
      return "/api"
          + template
              .replace("{id}", String.valueOf(boardId))
              .replace("{userId}", String.valueOf(Fixture.MARC))
              .replace("{invId}", String.valueOf(Fixture.INVITATION_INES_LAUNCH));
    }

    /** Ressource d'Alice : 103 (dans la corbeille) pour la restauration, 101 sinon. */
    int aliceBoard() {
      return isRestore() ? Fixture.OLD_TRASHED : Fixture.LAUNCH;
    }

    String body(String variant) {
      return switch (variant) {
        case "valide" ->
            switch (operationId) {
              case "createBoard", "updateBoard" -> "{\"title\":\"Matrice\"}";
              case "addMember" -> "{\"email\":\"dora@exemple.test\"}";
              case "changeMemberRole" -> "{\"role\":\"admin\"}";
              default -> "{}";
            };
        case "invalide" ->
            switch (operationId) {
              case "createBoard" -> "{\"title\":\"\"}";
              case "updateBoard" -> "{\"title\":42}";
              case "addMember" -> "{\"email\":\"pas-un-email\"}";
              case "changeMemberRole" -> "{\"role\":\"owner\"}";
              default -> "[]";
            };
        default -> "{";
      };
    }

    /** Message du 404 d'un non-membre (spec §5.3). */
    String notFoundMessage() {
      return isRestore() ? "Ce tableau n’est pas dans la corbeille." : "Tableau introuvable.";
    }
  }

  static List<Op> operations() {
    OpenAPI api = new OpenAPIV3Parser().read(OpenApiContracts.PUBLIC.toUri().toString());
    List<Op> ops = new ArrayList<>();
    for (Map.Entry<String, PathItem> e : api.getPaths().entrySet()) {
      e.getValue()
          .readOperationsMap()
          .forEach((m, o) -> ops.add(new Op(m.name(), e.getKey(), o.getOperationId())));
    }
    return ops;
  }

  @Test
  @DisplayName(
      "SC-BOARD-021 — la matrice couvre les 12 opérations T1, les 23 opérations T2, les 10"
          + " opérations T3, les 2 opérations T4 et les 3 opérations T5 du contrat")
  void matrixCoversContract() {
    assertThat(operations())
        .extracting(Op::operationId)
        .containsExactlyInAnyOrder(
            "listMyBoards",
            "createBoard",
            "getBoard",
            "updateBoard",
            "trashBoard",
            "toggleFavorite",
            "addMember",
            "changeMemberRole",
            "removeMember",
            "cancelInvitation",
            "listTrashedBoards",
            "restoreBoard",
            // T2 (lot D)
            "createList",
            "reorderLists",
            "updateList",
            "trashList",
            "archiveList",
            "restoreArchivedList",
            "listCards",
            "createCard",
            "listBoardCards",
            "getCard",
            "updateCard",
            "trashCard",
            "moveCard",
            "archiveCard",
            "restoreArchivedCard",
            "toggleAssignee",
            "getCardActivity",
            "listArchivedCards",
            "listArchivedLists",
            "getBoardTrash",
            "getBoardSnapshot",
            "restoreTrashedCard",
            "restoreTrashedList",
            // T3 (B-ADR-15 ; cas de matrice : T3AccessMatrixIT)
            "createLabel",
            "updateLabel",
            "deleteLabel",
            "createCustomField",
            "updateCustomField",
            "deleteCustomField",
            "setCustomValue",
            "addChecklistItem",
            "updateChecklistItem",
            "deleteChecklistItem",
            // T4 (B-ADR-16 ; cas de matrice : T4AccessMatrixIT)
            "addComment",
            "deleteComment",
            // T5 (B-ADR-17 ; cas de matrice : T5AccessMatrixIT)
            "purgeTrashedCard",
            "purgeTrashedList",
            "purgeTrashedBoard");
  }

  /** Opérations de T1 : les cas de T1 portent sur elles seules (les opérations T2 : t2*). */
  static List<Op> t1Operations() {
    return operations().stream()
        .filter(o -> LotDMatrix.T1_OPERATION_IDS.contains(o.operationId()))
        .toList();
  }

  static Stream<Arguments> nonMemberCases() {
    List<Arguments> out = new ArrayList<>();
    for (Op op : t1Operations()) {
      if (op.hasBoardId()) {
        for (String body : List.of("valide", "invalide", "non JSON")) {
          out.add(Arguments.of(op.operationId(), op, body));
        }
      }
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} — corps {2}")
  @MethodSource("nonMemberCases")
  @DisplayName(
      "SC-BOARD-021 / 006 — non-membre ≡ inexistant (statut, corps, en-têtes), 404 §5.3, 0 écriture, 0 outbox")
  void nonMemberIndistinguishable(String operationId, Op op, String variant) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response onAlice = send(op.method(), nadia(), op.path(op.aliceBoard()), op.body(variant));
    Response onMissing =
        send(op.method(), nadia(), op.path(Fixture.MISSING_BOARD), op.body(variant));
    Response ownerOnMissing =
        send(op.method(), alice(), op.path(Fixture.MISSING_BOARD), op.body(variant));

    assertError(onAlice, 404, op.notFoundMessage());
    assertIndistinguishable(onAlice, onMissing, operationId + " non-membre / inexistant");
    assertIndistinguishable(
        onAlice, ownerOnMissing, operationId + " non-membre / inexistant (propriétaire)");
    assertThat(BoardDatabase.dataFingerprint())
        .as("aucune écriture, aucun message d'outbox")
        .isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-BOARD-021 — tableau d'Alice dans la corbeille : non-membre → Tableau introuvable., membre → Ce tableau est dans la corbeille.")
  void trashedBoardForNonMemberAndMember() {
    Response nonMember = get(nadia(), "/api/boards/" + Fixture.OLD_TRASHED);
    assertError(nonMember, 404, "Tableau introuvable.");
    assertIndistinguishable(
        nonMember, get(nadia(), "/api/boards/" + Fixture.MISSING_BOARD), "corbeille / inexistant");
    assertError(
        get(carla(), "/api/boards/" + Fixture.OLD_TRASHED),
        404,
        "Ce tableau est dans la corbeille.");
    assertError(
        patch(nadia(), "/api/boards/" + Fixture.OLD_TRASHED, "{\"title\":\"x\"}"),
        404,
        "Tableau introuvable.");
  }

  /** Attendu, corps valide, pour owner (Alice), admin (Bruno), member (Carla). */
  static Stream<Arguments> roleCases() {
    String managerOnly = "Action réservée aux administrateurs du tableau.";
    return Stream.of(
        Arguments.of("listMyBoards", "owner", 200, null),
        Arguments.of("listMyBoards", "admin", 200, null),
        Arguments.of("listMyBoards", "member", 200, null),
        Arguments.of("createBoard", "owner", 201, null),
        Arguments.of("createBoard", "member", 201, null),
        Arguments.of("getBoard", "owner", 200, null),
        Arguments.of("getBoard", "admin", 200, null),
        Arguments.of("getBoard", "member", 200, null),
        Arguments.of("updateBoard", "owner", 200, null),
        Arguments.of("updateBoard", "admin", 200, null),
        Arguments.of("updateBoard", "member", 200, null),
        Arguments.of("trashBoard", "owner", 204, null),
        Arguments.of("trashBoard", "admin", 403, "Seul le propriétaire peut supprimer le tableau."),
        Arguments.of(
            "trashBoard", "member", 403, "Seul le propriétaire peut supprimer le tableau."),
        Arguments.of("toggleFavorite", "owner", 200, null),
        Arguments.of("toggleFavorite", "admin", 200, null),
        Arguments.of("toggleFavorite", "member", 200, null),
        Arguments.of("addMember", "owner", 201, null),
        Arguments.of("addMember", "admin", 201, null),
        Arguments.of("addMember", "member", 403, managerOnly),
        Arguments.of("changeMemberRole", "owner", 200, null),
        Arguments.of("changeMemberRole", "admin", 200, null),
        Arguments.of("changeMemberRole", "member", 403, managerOnly),
        Arguments.of("removeMember", "owner", 204, null),
        Arguments.of("removeMember", "admin", 204, null),
        Arguments.of("removeMember", "member", 403, managerOnly),
        Arguments.of("cancelInvitation", "owner", 204, null),
        Arguments.of("cancelInvitation", "admin", 204, null),
        Arguments.of("cancelInvitation", "member", 403, managerOnly),
        Arguments.of("listTrashedBoards", "owner", 200, null),
        Arguments.of("listTrashedBoards", "member", 200, null),
        Arguments.of("restoreBoard", "owner", 200, null),
        Arguments.of(
            "restoreBoard",
            "admin",
            403,
            "Seul le propriétaire du tableau peut le restaurer ou le supprimer."),
        Arguments.of(
            "restoreBoard",
            "member",
            403,
            "Seul le propriétaire du tableau peut le restaurer ou le supprimer."));
  }

  private static String token(String role) {
    return switch (role) {
      case "owner" -> alice();
      case "admin" -> bruno();
      default -> carla();
    };
  }

  private static Op op(String operationId) {
    return operations().stream()
        .filter(o -> o.operationId().equals(operationId))
        .findFirst()
        .orElseThrow();
  }

  @ParameterizedTest(name = "{0} par {1} → {2}")
  @MethodSource("roleCases")
  @DisplayName("SC-BOARD-010 / 021 — rôles (corps valide) : statuts et messages 403 actuels")
  void roles(String operationId, String role, int status, String message) {
    Op op = op(operationId);
    Response r = send(op.method(), token(role), op.path(op.aliceBoard()), op.body("valide"));
    if (message == null) {
      assertStatus(r, status);
    } else {
      assertError(r, status, message);
    }
  }

  @ParameterizedTest(name = "{0} — corps {1}")
  @MethodSource("managerOnlyWithBadBodies")
  @DisplayName(
      "SC-BOARD-021 — accès avant le corps : simple membre + corps invalide ou non JSON → 403, jamais 400")
  void accessBeforeBody(String operationId, String variant) {
    Op op = op(operationId);
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    assertError(
        send(op.method(), carla(), op.path(op.aliceBoard()), op.body(variant)),
        403,
        "Action réservée aux administrateurs du tableau.");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
  }

  static Stream<Arguments> managerOnlyWithBadBodies() {
    List<Arguments> out = new ArrayList<>();
    for (String id : List.of("addMember", "changeMemberRole")) {
      for (String v : List.of("invalide", "non JSON")) {
        out.add(Arguments.of(id, v));
      }
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("allOperations")
  @DisplayName("SC-BOARD-021 — anonyme → 401 JWT Token not found, 0 écriture")
  void anonymous(String operationId) {
    Op op = op(operationId);
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    assertAuthError(
        send(op.method(), null, op.path(op.aliceBoard()), op.body("valide")),
        "JWT Token not found");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
  }

  static Stream<String> allOperations() {
    return t1Operations().stream().map(Op::operationId);
  }

  @Test
  @DisplayName(
      "SC-BOARD-021 — membre retiré pendant sa session → réponse du non-membre dès la requête suivante")
  void removedMemberGetsNonMemberAnswer() {
    String marc = marc();
    assertStatus(get(marc, "/api/boards/101"), 200);
    assertStatus(delete(alice(), "/api/boards/101/members/" + Fixture.MARC), 204);
    Response after = get(marc, "/api/boards/101");
    assertError(after, 404, "Tableau introuvable.");
    assertIndistinguishable(
        after, get(marc, "/api/boards/" + Fixture.MISSING_BOARD), "retiré / inexistant");
    assertThat(json(get(marc, "/api/boards"))).isEmpty();
  }

  @Test
  @DisplayName("SC-BOARD-021 — IDOR : le tableau d'Ève n'est pas lisible ni modifiable par Alice")
  void idor() {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    assertError(get(alice(), "/api/boards/" + Fixture.EVE_BOARD), 404, "Tableau introuvable.");
    assertError(
        delete(
            alice(),
            "/api/boards/" + Fixture.EVE_BOARD + "/invitations/" + Fixture.INVITATION_EVE_BOARD),
        404,
        "Tableau introuvable.");
    assertError(
        post(
            alice(),
            "/api/boards/" + Fixture.EVE_BOARD + "/members",
            "{\"email\":\"dora@exemple.test\"}"),
        404,
        "Tableau introuvable.");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
  }

  // ====================================================================== T2 (lot D)

  /** Opérations T2 du contrat × variantes de corps (corps seulement pour POST et PATCH). */
  static Stream<Arguments> t2NonMemberCases() {
    List<Arguments> out = new ArrayList<>();
    for (LotDMatrix.Op op : LotDMatrix.t2Operations()) {
      List<String> variants =
          op.hasBody() ? List.of("valide", "invalide", "non JSON") : List.of("sans corps");
      for (String variant : variants) {
        out.add(Arguments.of(op.operationId(), op, variant));
      }
    }
    return out.stream();
  }

  static Stream<Arguments> t2Operations() {
    return LotDMatrix.t2Operations().stream().map(op -> Arguments.of(op.operationId(), op));
  }

  private static String t2Token(T2Actor actor) {
    return switch (actor) {
      case OWNER -> alice();
      case ADMIN -> bruno();
      case MEMBER -> carla();
      case MEMBER_2 -> marc();
      case NON_MEMBER -> nadia();
      case ANONYMOUS -> null;
    };
  }

  private static String dora() {
    return TOKENS.identity(Fixture.DORA_EMAIL, Fixture.DORA);
  }

  /**
   * Témoin : la route existe (le propriétaire obtient le statut nominal sur la ressource d'Alice).
   * Sans lui, le 404 générique d'une route inconnue ressemblerait au 404 « Ressource introuvable. »
   * d'un non-membre et le test passerait pour la mauvaise raison avant l'étape 2. Joué en dernier :
   * l'appel nominal écrit.
   */
  private void assertT2RouteExists(LotDMatrix.Op op) {
    assertStatus(
        send(op.method(), alice(), op.pathWithQuery(op.aliceId()), op.body("valide")),
        op.spec().nominalStatus());
  }

  @Test
  @DisplayName(
      "SC-LIST-008 / SC-CARD-030 / SC-ACTIVITY-007 / SC-TRASH-009 — la matrice T2 couvre 23 opérations, chacune avec le 404 du contrat attendu et une spécification")
  void t2MatrixCoversContract() {
    List<LotDMatrix.Op> ops = LotDMatrix.t2Operations();
    assertThat(ops)
        .extracting(LotDMatrix.Op::operationId)
        .containsExactlyInAnyOrderElementsOf(LotDMatrix.T2_OPERATION_IDS);
    // BoardNotFound pour /boards/{id}/…, ChildNotFound pour /lists et /cards, NotInTrash pour
    // /trash/…
    for (LotDMatrix.Op op : ops) {
      LotDMatrix.NotFound expected =
          op.template().startsWith("/trash/")
              ? LotDMatrix.NotFound.NOT_IN_TRASH
              : op.template().startsWith("/boards/")
                  ? LotDMatrix.NotFound.BOARD
                  : LotDMatrix.NotFound.CHILD;
      assertThat(op.notFound())
          .as("%s %s : réponse 404 du contrat", op.method(), op.template())
          .isEqualTo(expected);
      assertThat(op.spec()).as("spécification de %s", op.operationId()).isNotNull();
    }
  }

  @ParameterizedTest(name = "{0} — corps {2}")
  @MethodSource("t2NonMemberCases")
  @DisplayName(
      "SC-LIST-008 / SC-CARD-030 / SC-ACTIVITY-007 / SC-TRASH-009 (E1, U8-a) — non-membre ≡ inexistant (statut, corps, en-têtes), 404 du contrat, 0 écriture, 0 outbox, accès avant le corps")
  void t2NonMemberIndistinguishable(String operationId, LotDMatrix.Op op, String variant) {
    BoardDatabase.loadT2();
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String body = op.body(variant);
    Response onAlice = send(op.method(), nadia(), op.pathWithQuery(op.aliceId()), body);
    Response onMissing = send(op.method(), nadia(), op.pathWithQuery(op.missingId()), body);
    Response ownerOnMissing = send(op.method(), alice(), op.pathWithQuery(op.missingId()), body);

    assertError(onAlice, 404, op.notFound().message());
    assertIndistinguishable(onAlice, onMissing, operationId + " non-membre / inexistant");
    assertIndistinguishable(
        onAlice, ownerOnMissing, operationId + " non-membre / inexistant (propriétaire)");
    assertThat(BoardDatabase.dataFingerprint())
        .as("aucune écriture, aucun message d'outbox")
        .isEqualTo(before);
    assertT2RouteExists(op);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t2Operations")
  @DisplayName(
      "SC-LIST-008 / SC-CARD-030 — IDOR entre tableaux : Dora (membre du tableau B seulement) sur le tableau d'Alice, Alice sur le tableau B → 404 indiscernable d'un id inexistant, 0 écriture")
  void t2CrossBoardIdor(String operationId, LotDMatrix.Op op) {
    BoardDatabase.loadT2();
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String body = op.body("valide");

    Response doraOnAlice = send(op.method(), dora(), op.pathWithQuery(op.aliceId()), body);
    Response doraOnMissing = send(op.method(), dora(), op.pathWithQuery(op.missingId()), body);
    assertError(doraOnAlice, 404, op.notFound().message());
    assertIndistinguishable(
        doraOnAlice, doraOnMissing, operationId + " Dora sur le tableau d'Alice");

    Response aliceOnB = send(op.method(), alice(), op.pathWithQuery(op.otherBoardId()), body);
    Response aliceOnMissing = send(op.method(), alice(), op.pathWithQuery(op.missingId()), body);
    assertError(aliceOnB, 404, op.notFound().message());
    assertIndistinguishable(aliceOnB, aliceOnMissing, operationId + " Alice sur le tableau B");

    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertT2RouteExists(op);
  }

  /** Acteurs membres du tableau T2 : owner, admin, member, second member. */
  static Stream<Arguments> t2RoleCases() {
    List<Arguments> out = new ArrayList<>();
    for (LotDMatrix.Op op : LotDMatrix.t2Operations()) {
      for (T2Actor actor :
          List.of(T2Actor.OWNER, T2Actor.ADMIN, T2Actor.MEMBER, T2Actor.MEMBER_2)) {
        out.add(Arguments.of(op.operationId(), actor, op));
      }
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} par {1}")
  @MethodSource("t2RoleCases")
  @DisplayName(
      "SC-LIST-008 / SC-CARD-030 — rôles T2 : tout membre (owner, admin, member) obtient le statut nominal, jamais 403 ni 404")
  void t2Roles(String operationId, T2Actor actor, LotDMatrix.Op op) {
    BoardDatabase.loadT2();
    Response r =
        send(op.method(), t2Token(actor), op.pathWithQuery(op.aliceId()), op.body("valide"));
    assertStatus(r, op.spec().nominalStatus());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("t2Operations")
  @DisplayName(
      "SC-LIST-008 / SC-CARD-030 — anonyme → 401 JWT Token not found, aucune donnée de la ressource, 0 écriture")
  void t2Anonymous(String operationId, LotDMatrix.Op op) {
    BoardDatabase.loadT2();
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response r = send(op.method(), null, op.pathWithQuery(op.aliceId()), op.body("valide"));
    assertAuthError(r, "JWT Token not found");
    assertThat(r.asString()).doesNotContain(T2Fixture.BOARD_TITLE);
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertT2RouteExists(op);
  }

  static Stream<Arguments> t2BadTokens() {
    List<Arguments> out = new ArrayList<>();
    for (LotDMatrix.Op op : LotDMatrix.t2Operations()) {
      out.add(Arguments.of(op.operationId(), "expiré", op, "Expired JWT Token"));
      out.add(Arguments.of(op.operationId(), "signature falsifiée", op, "Invalid JWT Token"));
      out.add(Arguments.of(op.operationId(), "alg none", op, "Invalid JWT Token"));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "{0} — jeton {1}")
  @MethodSource("t2BadTokens")
  @DisplayName(
      "SC-LIST-008 / SC-CARD-030 — jeton expiré ou falsifié → 401 (jamais 404 ni 200), 0 écriture")
  void t2ExpiredOrForgedToken(String operationId, String kind, LotDMatrix.Op op, String message) {
    BoardDatabase.loadT2();
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String token =
        switch (kind) {
          case "expiré" -> TOKENS.expired(Fixture.ALICE_EMAIL);
          case "signature falsifiée" -> TOKENS.badSignature(Fixture.ALICE_EMAIL);
          default -> TOKENS.algNone(Fixture.ALICE_EMAIL);
        };
    Response r = send(op.method(), token, op.pathWithQuery(op.aliceId()), op.body("valide"));
    assertAuthError(r, message);
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertT2RouteExists(op);
  }

  @Test
  @DisplayName(
      "SC-TRASH-009 / SC-LIST-007 — tableau d'Alice dans la corbeille : non-membre → 404 indiscernable d'un id inexistant, membre → message « corbeille » du contrat")
  void t2TrashedBoardForNonMemberAndMember() {
    BoardDatabase.loadT2();
    int list = T2Fixture.TRASHED_BOARD_LIST;
    int card = T2Fixture.TRASHED_BOARD_CARD;
    int board = T2Fixture.TRASHED_BOARD;
    Map<String, Object> before = BoardDatabase.dataFingerprint();

    // Non-membre : indiscernable d'un identifiant inexistant.
    for (String[] route :
        List.of(
            new String[] {"GET", "/api/lists/%d/cards", "list"},
            new String[] {"POST", "/api/lists/%d/cards", "list"},
            new String[] {"GET", "/api/cards/%d", "card"},
            new String[] {"POST", "/api/cards/%d/archive", "card"},
            new String[] {"GET", "/api/cards/%d/activity", "card"},
            new String[] {"GET", "/api/boards/%d/archived", "board"},
            new String[] {"GET", "/api/boards/%d/trash", "board"},
            new String[] {"POST", "/api/trash/cards/%d/restore", "card"},
            new String[] {"POST", "/api/trash/lists/%d/restore", "list"})) {
      int onTrashed =
          switch (route[2]) {
            case "list" -> list;
            case "card" -> card;
            default -> board;
          };
      int missing = "board".equals(route[2]) ? Fixture.MISSING_BOARD : LotDMatrix.MISSING_CHILD;
      String body = "POST".equals(route[0]) ? "{\"title\":\"x\"}" : null;
      Response nonMember = send(route[0], nadia(), route[1].formatted(onTrashed), body);
      Response unknown = send(route[0], nadia(), route[1].formatted(missing), body);
      assertStatus(nonMember, 404);
      assertIndistinguishable(nonMember, unknown, route[0] + " " + route[1] + " non-membre");
    }

    // Membre : messages « corbeille » du contrat.
    assertError(
        get(alice(), "/api/lists/" + list + "/cards"), 404, "Cet élément est dans la corbeille.");
    assertError(get(alice(), "/api/cards/" + card), 404, "Cet élément est dans la corbeille.");
    assertError(
        get(alice(), "/api/boards/" + board + "/archived"),
        404,
        "Ce tableau est dans la corbeille.");
    assertError(
        get(alice(), "/api/boards/" + board + "/trash"), 404, "Ce tableau est dans la corbeille.");
    // Carte et liste pas elles-mêmes dans la corbeille (seul leur tableau l'est).
    assertError(
        post(alice(), "/api/trash/cards/" + card + "/restore", null),
        404,
        "Cet élément n’est pas dans la corbeille.");
    assertError(
        post(alice(), "/api/trash/lists/" + list + "/restore", null),
        404,
        "Cet élément n’est pas dans la corbeille.");
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);

    // Carte et liste elles-mêmes dans la corbeille, dans un tableau dans la corbeille.
    BoardDatabase.rootExecute(
        "UPDATE card SET deleted_at = '2026-11-25 09:00:00', deleted_by_id = ? WHERE id = ?",
        Fixture.ALICE,
        card);
    BoardDatabase.rootExecute(
        "UPDATE board_list SET deleted_at = '2026-11-25 09:00:00', deleted_by_id = ? WHERE id = ?",
        Fixture.ALICE,
        list);
    Map<String, Object> trashedBefore = BoardDatabase.dataFingerprint();
    for (String[] route :
        List.of(
            new String[] {"/api/trash/cards/%d/restore", "card"},
            new String[] {"/api/trash/lists/%d/restore", "list"})) {
      int id = "card".equals(route[1]) ? card : list;
      String path = route[0].formatted(id);
      assertError(post(alice(), path, null), 404, "Ce tableau est dans la corbeille.");
      Response nonMember = post(nadia(), path, null);
      assertError(nonMember, 404, "Cet élément n’est pas dans la corbeille.");
      assertIndistinguishable(
          nonMember,
          post(nadia(), route[0].formatted(LotDMatrix.MISSING_CHILD), null),
          "POST " + route[0] + " non-membre, élément et tableau dans la corbeille");
    }
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(trashedBefore);
  }

  @Test
  @DisplayName(
      "SC-TRASH-009 — restauration d'une carte ou d'une liste de la corbeille par un non-membre → « Cet élément n’est pas dans la corbeille. »")
  void t2RestoreTrashedByNonMemberUsesNotInTrashMessage() {
    BoardDatabase.loadT2();
    assertError(
        post(nadia(), "/api/trash/cards/" + T2Fixture.CARD_TRASHED + "/restore", null),
        404,
        "Cet élément n’est pas dans la corbeille.");
    assertError(
        post(nadia(), "/api/trash/lists/" + T2Fixture.LIST_TRASHED + "/restore", null),
        404,
        "Cet élément n’est pas dans la corbeille.");
  }

  @Test
  @DisplayName(
      "SC-CARD-030 — membre retiré pendant sa session : réponse du non-membre dès la requête suivante sur les routes T2")
  void t2RemovedMemberGetsNonMemberAnswer() {
    BoardDatabase.loadT2();
    String marc = marc();
    assertStatus(get(marc, "/api/cards/" + T2Fixture.CARD_C), 200);
    assertStatus(
        delete(alice(), "/api/boards/" + T2Fixture.BOARD + "/members/" + Fixture.MARC), 204);
    Response after = get(marc, "/api/cards/" + T2Fixture.CARD_C);
    assertError(after, 404, "Ressource introuvable.");
    assertIndistinguishable(
        after,
        get(marc, "/api/cards/" + LotDMatrix.MISSING_CHILD),
        "membre retiré / carte inexistante");
    assertError(
        get(marc, "/api/boards/" + T2Fixture.BOARD + "/trash"), 404, "Tableau introuvable.");
  }
}
