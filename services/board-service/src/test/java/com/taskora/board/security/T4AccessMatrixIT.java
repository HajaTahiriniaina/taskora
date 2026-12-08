package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotDMatrix;
import com.taskora.board.support.StorageInspectionStub;
import com.taskora.board.support.T2Actor;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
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
 * SC-COMMENT-017 — matrice d'accès des 2 opérations T4, générée depuis le contrat ({@link
 * LotDMatrix#contractOperations()}) : opération × {owner, admin, member, second member, non-membre,
 * Dora (tableau B), anonyme, jeton expiré ou falsifié} × {ressource du tableau T4, identifiant
 * inexistant, ressource du tableau B, corbeille}. Non-membre ≡ inexistant (statut, corps, en-têtes)
 * ; accès vérifié AVANT le corps ; aucun appel d'inspection du stockage sur un refus (le corps «
 * valide » contient un fichier inconnu) ; 0 écriture sur chaque refus. Chaque cas de refus finit
 * par un témoin « la route existe ».
 */
class T4AccessMatrixIT extends T4ApiTestBase {
  private static final Set<String> T4_OPERATION_IDS = Set.of("addComment", "deleteComment");
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String IN_TRASH = "Cet élément est dans la corbeille.";
  private static final int MISSING = 8_888_888;
  private static final String NEW_KEY = T4Fixture.fileKey(77, "matrice.pdf");

  /** Opération T4 jouée par la matrice. */
  record Op(String operationId, String method, String template) {
    boolean isAdd() {
      return "addComment".equals(operationId);
    }

    String path(Object id) {
      return "/api" + template.replace("{id}", String.valueOf(id));
    }

    /** Ressource du tableau T4 (carte ou commentaire de Carla). */
    String alicePath() {
      return path(isAdd() ? T4Fixture.CARD : T4Fixture.COMMENT_CARLA);
    }

    String missingPath() {
      return path(MISSING);
    }

    String otherBoardPath() {
      return path(isAdd() ? T4Fixture.CARD_B : T4Fixture.COMMENT_BOARD_B);
    }

    String body(String variant) {
      if (!isAdd()) {
        return null;
      }
      return switch (variant) {
        case "valide" ->
            "{\"content\":\"<p>t4-secret-matrice <a href=\\\"/uploads/"
                + NEW_KEY
                + "\\\">f</a></p>\"}";
        case "invalide" -> "{\"content\":42}";
        case "vide" -> "{\"content\":\"<p></p>\"}";
        case "non objet" -> "[]";
        default -> "{";
      };
    }

    @Override
    public String toString() {
      return operationId;
    }
  }

  static List<Op> operations() {
    List<Op> ops = new ArrayList<>();
    for (LotDMatrix.Op o : LotDMatrix.contractOperations()) {
      if (T4_OPERATION_IDS.contains(o.operationId())) {
        ops.add(new Op(o.operationId(), o.method(), o.template()));
      }
    }
    return ops;
  }

  static Stream<Arguments> ops() {
    return operations().stream().map(op -> Arguments.of(op.operationId(), op));
  }

  static Stream<Arguments> nonMemberCases() {
    List<Arguments> out = new ArrayList<>();
    for (Op op : operations()) {
      List<String> variants =
          op.isAdd()
              ? List.of("valide", "invalide", "vide", "non JSON", "non objet")
              : List.of("-");
      for (String v : variants) {
        out.add(Arguments.of(op.operationId(), op, v));
      }
    }
    return out.stream();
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

  /** Témoin : la route existe (statut nominal pour l'owner). Joué en dernier : il écrit. */
  private void assertRouteExists(Op op) {
    if (op.isAdd()) {
      assertStatus(post(owner(), op.path(T4Fixture.CARD_BLANK), content("<p>témoin</p>")), 201);
    } else {
      assertStatus(delete(owner(), op.path(T4Fixture.COMMENT_DAN)), 204);
    }
  }

  private static void assertNoInspection() {
    assertThat(StorageInspectionStub.calls()).as("aucun appel d'inspection sur un refus").isEmpty();
  }

  // ------------------------------------------------------------------ contrat

  @Test
  @DisplayName(
      "SC-COMMENT-017 — la matrice T4 couvre les 2 opérations du contrat, chacune avec le 404 ChildNotFound")
  void matrixCoversContract() {
    assertThat(operations())
        .extracting(Op::operationId)
        .containsExactlyInAnyOrderElementsOf(T4_OPERATION_IDS);
    for (LotDMatrix.Op o : LotDMatrix.contractOperations()) {
      if (T4_OPERATION_IDS.contains(o.operationId())) {
        assertThat(o.notFound()).as(o.operationId()).isEqualTo(LotDMatrix.NotFound.CHILD);
      }
    }
  }

  // ------------------------------------------------------------------ non-membre, inexistant

  @ParameterizedTest(name = "{0} — corps {2}")
  @MethodSource("nonMemberCases")
  @DisplayName(
      "SC-COMMENT-017 (U8-a) — non-membre ≡ inexistant (statut, corps, en-têtes), 404 Ressource introuvable., accès avant le corps, aucune inspection, 0 écriture")
  void nonMemberIndistinguishable(String operationId, Op op, String variant) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String body = op.body(variant);
    Response onAlice = send(op.method(), nonMember(), op.alicePath(), body);
    Response onMissing = send(op.method(), nonMember(), op.missingPath(), body);
    Response ownerOnMissing = send(op.method(), owner(), op.missingPath(), body);
    assertError(onAlice, 404, NOT_FOUND);
    assertIndistinguishable(onAlice, onMissing, operationId + " non-membre / inexistant");
    assertIndistinguishable(onAlice, ownerOnMissing, operationId + " inexistant (owner)");
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);
    assertNoInspection();
    assertRouteExists(op);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-COMMENT-017 — IDOR entre tableaux : Dora sur la ressource du tableau T4, Alice sur celle du tableau B → 404 indiscernable d'un inexistant, 0 écriture, aucune inspection")
  void crossBoardIdor(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String body = op.body("valide");
    Response doraOnT4 = send(op.method(), dora(), op.alicePath(), body);
    assertError(doraOnT4, 404, NOT_FOUND);
    assertIndistinguishable(
        doraOnT4, send(op.method(), dora(), op.missingPath(), body), operationId + " Dora");
    Response aliceOnB = send(op.method(), owner(), op.otherBoardPath(), body);
    assertError(aliceOnB, 404, NOT_FOUND);
    assertIndistinguishable(
        aliceOnB, send(op.method(), owner(), op.missingPath(), body), operationId + " Alice sur B");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertNoInspection();
    assertRouteExists(op);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName(
      "SC-COMMENT-017 — identifiant non numérique ou hors bornes (E12) → 404 Ressource introuvable., 0 écriture")
  void nonNumericIds(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    for (String id : List.of("abc", "0", "-1", "1.5", "99999999999", "1e3")) {
      assertError(send(op.method(), owner(), op.path(id), op.body("valide")), 404, NOT_FOUND);
    }
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertNoInspection();
  }

  // ------------------------------------------------------------------ rôles, anonyme, jetons

  static Stream<Arguments> roleCases() {
    return Stream.of(T2Actor.OWNER, T2Actor.ADMIN, T2Actor.MEMBER, T2Actor.MEMBER_2)
        .map(a -> Arguments.of(a));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("roleCases")
  @DisplayName(
      "SC-COMMENT-017 — tout membre (owner, admin, member) commente : 201 ; aucun contrôle de rôle sur addComment")
  void anyMemberComments(T2Actor actor) {
    assertStatus(
        post(token(actor), "/api/cards/" + T4Fixture.CARD + "/comments", content("<p>rôle</p>")),
        201);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ops")
  @DisplayName("SC-COMMENT-017 — anonyme → 401 JWT Token not found, 0 écriture, aucune inspection")
  void anonymous(String operationId, Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response r = send(op.method(), null, op.alicePath(), op.body("valide"));
    assertAuthError(r, "JWT Token not found");
    assertThat(r.asString()).doesNotContain("t4-secret");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertNoInspection();
    assertRouteExists(op);
  }

  @ParameterizedTest(name = "{0} — jeton {1}")
  @MethodSource("badTokens")
  @DisplayName("SC-COMMENT-017 — jeton expiré ou falsifié → 401 (jamais 404 ni 2xx), 0 écriture")
  void expiredOrForgedToken(String operationId, String kind, Op op, String message) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String token =
        switch (kind) {
          case "expiré" -> TOKENS.expired(Fixture.ALICE_EMAIL);
          case "signature falsifiée" -> TOKENS.badSignature(Fixture.ALICE_EMAIL);
          default -> TOKENS.algNone(Fixture.ALICE_EMAIL);
        };
    assertAuthError(send(op.method(), token, op.alicePath(), op.body("valide")), message);
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertNoInspection();
    assertRouteExists(op);
  }

  // ------------------------------------------------------------------ corbeille, archive

  @Test
  @DisplayName(
      "SC-COMMENT-017 — carte, liste ou tableau dans la corbeille : membre → 404 Cet élément est dans la corbeille., avant le corps (invalide, vide, non JSON), aucune inspection ; non-membre ≡ inexistant")
  void trashed() {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Op add = operations().stream().filter(Op::isAdd).findFirst().orElseThrow();
    for (int card :
        List.of(
            T4Fixture.CARD_TRASHED,
            T4Fixture.CARD_IN_TRASHED_LIST,
            T4Fixture.CARD_IN_TRASHED_BOARD)) {
      for (String variant : List.of("valide", "invalide", "vide", "non JSON", "non objet")) {
        assertError(t4.addComment(member(), card, add.body(variant)), 404, IN_TRASH);
      }
      assertIndistinguishable(
          t4.addComment(nonMember(), card, add.body("valide")),
          t4.addComment(nonMember(), MISSING, add.body("valide")),
          "carte " + card + " non-membre");
    }
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertNoInspection();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-017 — Nadia (non-membre) avec un corps contenant 50 fichiers inconnus : 404, aucune inspection")
  void refusalNeverInspects() {
    StringBuilder html = new StringBuilder("<p>");
    for (int i = 0; i < 50; i++) {
      html.append("<a href=\"/uploads/")
          .append(T4Fixture.fileKey(100 + i, "f.pdf"))
          .append("\">f</a>");
    }
    assertNoWrites(() ->
        assertError(
            t4.comment(nonMember(), T4Fixture.CARD, html.append("</p>").toString()),
            404,
            NOT_FOUND));
    assertNoInspection();
  }
}
