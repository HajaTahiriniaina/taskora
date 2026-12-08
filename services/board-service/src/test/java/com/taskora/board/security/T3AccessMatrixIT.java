package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotDMatrix;
import com.taskora.board.support.T2Actor;
import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import com.taskora.board.support.T3Matrix;
import io.restassured.response.Response;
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
 * SC-CARD-021, SC-CARD-048 — matrice d'accès des 10 opérations T3, générée depuis le contrat
 * ({@link T3Matrix}) : opération × {owner, admin, member, second member, non-membre, anonyme, jeton
 * expiré ou falsifié} × {ressource d'Alice, identifiant inexistant, ressource du tableau B}. Tout
 * membre peut tout faire (aucun 403) ; non-membre ≡ inexistant (statut, corps, en-têtes) ; accès
 * vérifié avant le corps ; tableau, liste ou carte dans la corbeille ; carte archivée autorisée ;
 * champ d'un autre tableau (H5) ; 0 écriture sur chaque refus. Chaque cas de refus finit par un
 * témoin « la route existe » (le 404 d'une route inconnue ne doit pas faire passer le test).
 */
class T3AccessMatrixIT extends T3ApiTestBase {
  private static final String CHILD_TRASHED = "Cet élément est dans la corbeille.";
  private static final String BOARD_TRASHED = "Ce tableau est dans la corbeille.";
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String BOARD_NOT_FOUND = "Tableau introuvable.";
  private static final String OTHER_BOARD_FIELD = "Champ introuvable sur ce tableau.";

  static Stream<Arguments> operations() {
    return T3Matrix.operations().stream().map(op -> Arguments.of(op.operationId(), op));
  }

  static Stream<Arguments> nonMemberCases() {
    List<Arguments> out = new ArrayList<>();
    for (T3Matrix.Op op : T3Matrix.operations()) {
      List<String> variants =
          op.hasBody()
              ? List.of("valide", "invalide", "non JSON", "non objet")
              : List.of("sans corps");
      for (String variant : variants) {
        out.add(Arguments.of(op.operationId(), op, variant));
      }
    }
    return out.stream();
  }

  static Stream<Arguments> roleCases() {
    List<Arguments> out = new ArrayList<>();
    for (T3Matrix.Op op : T3Matrix.operations()) {
      for (T2Actor actor :
          List.of(T2Actor.OWNER, T2Actor.ADMIN, T2Actor.MEMBER, T2Actor.MEMBER_2)) {
        out.add(Arguments.of(op.operationId(), actor, op));
      }
    }
    return out.stream();
  }

  static Stream<Arguments> badTokens() {
    List<Arguments> out = new ArrayList<>();
    for (T3Matrix.Op op : T3Matrix.operations()) {
      out.add(Arguments.of(op.operationId(), "expiré", op, "Expired JWT Token"));
      out.add(Arguments.of(op.operationId(), "signature falsifiée", op, "Invalid JWT Token"));
      out.add(Arguments.of(op.operationId(), "alg none", op, "Invalid JWT Token"));
    }
    return out.stream();
  }

  /**
   * Témoin : la route existe (le propriétaire obtient le statut nominal sur la ressource d'Alice).
   * Joué en dernier : l'appel nominal écrit.
   */
  private void assertRouteExists(T3Matrix.Op op) {
    assertStatus(
        send(op.method(), owner(), op.alicePath(), op.body("valide")), op.spec().nominalStatus());
  }

  // ------------------------------------------------------------------ couverture du contrat

  @Test
  @DisplayName(
      "SC-CARD-048 — la matrice T3 couvre les 10 opérations du contrat, chacune avec le 404 du"
          + " contrat (BoardNotFound pour /boards/{id}/…, ChildNotFound sinon) et une spécification")
  void matrixCoversContract() {
    List<T3Matrix.Op> ops = T3Matrix.operations();
    assertThat(ops)
        .extracting(T3Matrix.Op::operationId)
        .containsExactlyInAnyOrderElementsOf(T3Matrix.T3_OPERATION_IDS);
    for (T3Matrix.Op op : ops) {
      LotDMatrix.NotFound expected =
          op.template().startsWith("/boards/")
              ? LotDMatrix.NotFound.BOARD
              : LotDMatrix.NotFound.CHILD;
      assertThat(op.notFound())
          .as("%s %s : réponse 404 du contrat", op.method(), op.template())
          .isEqualTo(expected);
      assertThat(op.spec()).as("spécification de %s", op.operationId()).isNotNull();
    }
  }

  // ------------------------------------------------------------------ non-membre, inexistant

  @ParameterizedTest(name = "{0} — corps {2}")
  @MethodSource("nonMemberCases")
  @DisplayName(
      "SC-CARD-048 (U8-a) — non-membre ≡ inexistant (statut, corps, en-têtes), 404 du contrat,"
          + " 0 écriture, accès vérifié avant le corps (corps invalide, non JSON, non objet)")
  void nonMemberIndistinguishable(String operationId, T3Matrix.Op op, String variant) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String body = op.body(variant);
    Response onAlice = send(op.method(), nonMember(), op.alicePath(), body);
    Response onMissing = send(op.method(), nonMember(), op.missingPath(), body);
    Response ownerOnMissing = send(op.method(), owner(), op.missingPath(), body);

    assertError(onAlice, 404, op.notFound().message());
    assertIndistinguishable(onAlice, onMissing, operationId + " non-membre / inexistant");
    assertIndistinguishable(
        onAlice, ownerOnMissing, operationId + " non-membre / inexistant (propriétaire)");
    assertThat(BoardDatabase.dataFingerprint())
        .as("aucune écriture, aucun message d'outbox")
        .isEqualTo(before);
    assertRouteExists(op);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("operations")
  @DisplayName(
      "SC-CARD-021 / SC-CARD-048 — IDOR entre tableaux : Dora (membre du tableau B seulement) sur"
          + " la ressource d'Alice, Alice sur celle du tableau B (étiquette, champ, élément de"
          + " checklist par leur propre route) → 404 indiscernable d'un id inexistant, 0 écriture")
  void crossBoardIdor(String operationId, T3Matrix.Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String body = op.body("valide");

    Response doraOnAlice = send(op.method(), dora(), op.alicePath(), body);
    Response doraOnMissing = send(op.method(), dora(), op.missingPath(), body);
    assertError(doraOnAlice, 404, op.notFound().message());
    assertIndistinguishable(doraOnAlice, doraOnMissing, operationId + " Dora sur Alice");

    Response aliceOnB = send(op.method(), owner(), op.otherBoardPath(), body);
    Response aliceOnMissing = send(op.method(), owner(), op.missingPath(), body);
    assertError(aliceOnB, 404, op.notFound().message());
    assertIndistinguishable(aliceOnB, aliceOnMissing, operationId + " Alice sur le tableau B");

    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);
    assertRouteExists(op);
  }

  // ------------------------------------------------------------------ rôles, anonyme, jetons

  @ParameterizedTest(name = "{0} par {1}")
  @MethodSource("roleCases")
  @DisplayName(
      "SC-CARD-021 — tout membre (owner, admin, member) obtient le statut nominal, jamais 403 ni"
          + " 404 (aucun contrôle de rôle en T3)")
  void roles(String operationId, T2Actor actor, T3Matrix.Op op) {
    Response r = send(op.method(), token(actor), op.alicePath(), op.body("valide"));
    assertStatus(r, op.spec().nominalStatus());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("operations")
  @DisplayName(
      "SC-CARD-048 — anonyme → 401 JWT Token not found, aucune donnée de la ressource, 0"
          + " écriture")
  void anonymous(String operationId, T3Matrix.Op op) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    Response r = send(op.method(), null, op.alicePath(), op.body("valide"));
    assertAuthError(r, "JWT Token not found");
    assertThat(r.asString()).doesNotContain("Tableau T3 Alice", "Urgent t3", "Commentaire");
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertRouteExists(op);
  }

  @ParameterizedTest(name = "{0} — jeton {1}")
  @MethodSource("badTokens")
  @DisplayName("SC-CARD-048 — jeton expiré ou falsifié → 401 (jamais 404 ni 2xx), 0 écriture")
  void expiredOrForgedToken(String operationId, String kind, T3Matrix.Op op, String message) {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    String token =
        switch (kind) {
          case "expiré" -> TOKENS.expired(Fixture.ALICE_EMAIL);
          case "signature falsifiée" -> TOKENS.badSignature(Fixture.ALICE_EMAIL);
          default -> TOKENS.algNone(Fixture.ALICE_EMAIL);
        };
    Response r = send(op.method(), token, op.alicePath(), op.body("valide"));
    assertAuthError(r, message);
    assertThat(BoardDatabase.dataFingerprint()).isEqualTo(before);
    assertRouteExists(op);
  }

  // ------------------------------------------------------------------ corbeille, archive

  @Test
  @DisplayName(
      "SC-CARD-048 — tableau dans la corbeille : membre → « Ce tableau est dans la corbeille. »"
          + " sur /boards/{id}/…, étiquettes et champs ; « Cet élément est dans la corbeille. »"
          + " sur ses cartes et éléments ; non-membre ≡ inexistant ; 0 écriture")
  void trashedBoard() {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    int board = T3Fixture.BOARD_TRASHED;
    assertError(t3.createLabel(owner(), board, "{\"name\":\"x\"}"), 404, BOARD_TRASHED);
    assertError(t3.createField(owner(), board, "{\"name\":\"x\"}"), 404, BOARD_TRASHED);
    // Carla, simple membre du tableau dans la corbeille : même réponse.
    assertError(t3.createLabel(member(), board, "{\"name\":\"x\"}"), 404, BOARD_TRASHED);
    assertError(
        t3.updateLabel(owner(), T3Fixture.LABEL_TRASHED_BOARD, "{\"name\":\"x\"}"),
        404,
        BOARD_TRASHED);
    assertError(t3.deleteLabel(owner(), T3Fixture.LABEL_TRASHED_BOARD), 404, BOARD_TRASHED);
    assertError(
        t3.updateField(owner(), T3Fixture.FIELD_TRASHED_BOARD, "{\"name\":\"x\"}"),
        404,
        BOARD_TRASHED);
    assertError(t3.deleteField(owner(), T3Fixture.FIELD_TRASHED_BOARD), 404, BOARD_TRASHED);
    int card = T3Fixture.CARD_IN_TRASHED_BOARD;
    int item = T3Fixture.ITEM_OF_TRASHED_BOARD;
    assertError(
        t3.setRawValue(owner(), card, T3Fixture.FIELD_TRASHED_BOARD, "\"x\""), 404, CHILD_TRASHED);
    assertError(t3.addItem(owner(), card, "{\"content\":\"x\"}"), 404, CHILD_TRASHED);
    assertError(t3.updateItem(owner(), item, "{\"done\":true}"), 404, CHILD_TRASHED);
    assertError(t3.deleteItem(owner(), item), 404, CHILD_TRASHED);

    // Non-membre : indiscernable d'un identifiant inexistant.
    assertIndistinguishable(
        t3.createLabel(nonMember(), board, "{\"name\":\"x\"}"),
        t3.createLabel(nonMember(), Fixture.MISSING_BOARD, "{\"name\":\"x\"}"),
        "étiquette sur un tableau dans la corbeille, non-membre");
    assertError(t3.createField(nonMember(), board, "{\"name\":\"x\"}"), 404, BOARD_NOT_FOUND);
    assertIndistinguishable(
        t3.updateLabel(nonMember(), T3Fixture.LABEL_TRASHED_BOARD, "{\"name\":\"x\"}"),
        t3.updateLabel(nonMember(), T3Fixture.MISSING, "{\"name\":\"x\"}"),
        "étiquette d'un tableau dans la corbeille, non-membre");
    assertIndistinguishable(
        t3.deleteItem(nonMember(), item),
        t3.deleteItem(nonMember(), T3Fixture.MISSING),
        "élément d'un tableau dans la corbeille, non-membre");
    assertIndistinguishable(
        t3.setRawValue(nonMember(), card, T3Fixture.FIELD_TRASHED_BOARD, "\"x\""),
        t3.setRawValue(nonMember(), T3Fixture.MISSING, T3Fixture.FIELD_TRASHED_BOARD, "\"x\""),
        "valeur sur une carte d'un tableau dans la corbeille, non-membre");
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);
    assertStatus(t3.addItem(owner(), T3Fixture.CARD_BLANK, "{\"content\":\"témoin\"}"), 201);
  }

  @Test
  @DisplayName(
      "SC-CARD-048 — carte dans la corbeille, carte d'une liste dans la corbeille : « Cet élément"
          + " est dans la corbeille. » (valeur, ajout, modification, suppression d'élément) ; 0"
          + " écriture")
  void trashedCardAndList() {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    int[][] cards = {
      {T3Fixture.CARD_TRASHED, T3Fixture.ITEM_OF_TRASHED_CARD},
      {T3Fixture.CARD_IN_TRASHED_LIST, T3Fixture.ITEM_OF_CARD_IN_TRASHED_LIST}
    };
    for (int[] c : cards) {
      assertError(t3.setRawValue(owner(), c[0], T3Fixture.FIELD_F, "\"x\""), 404, CHILD_TRASHED);
      assertError(t3.setValue(owner(), c[0], T3Fixture.FIELD_F, null), 404, CHILD_TRASHED);
      assertError(t3.addItem(owner(), c[0], "{\"content\":\"x\"}"), 404, CHILD_TRASHED);
      assertError(t3.updateItem(member(), c[1], "{\"done\":true}"), 404, CHILD_TRASHED);
      assertError(t3.updateItem(member(), c[1], "{\"content\":\"x\"}"), 404, CHILD_TRASHED);
      assertError(t3.deleteItem(admin(), c[1]), 404, CHILD_TRASHED);
      // Accès avant le corps : un corps invalide reçoit aussi le 404 de corbeille.
      assertError(t3.addItem(owner(), c[0], "{\"content\":42}"), 404, CHILD_TRASHED);
      assertError(t3.updateItem(owner(), c[1], "["), 404, CHILD_TRASHED);
      // Non-membre : indiscernable d'un inexistant.
      assertIndistinguishable(
          t3.addItem(nonMember(), c[0], "{\"content\":\"x\"}"),
          t3.addItem(nonMember(), T3Fixture.MISSING, "{\"content\":\"x\"}"),
          "ajout sur une carte dans la corbeille, non-membre");
    }
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);
    assertStatus(t3.addItem(owner(), T3Fixture.CARD_BLANK, "{\"content\":\"témoin\"}"), 201);
  }

  @Test
  @DisplayName(
      "SC-CARD-021 — carte archivée : checklist et valeurs restent modifiables par tout membre"
          + " (aucun contrôle d'archive, §1.3)")
  void archivedCardIsWritable() {
    int card = T3Fixture.CARD_ARCHIVED;
    assertStatus(t3.setRawValue(member(), card, T3Fixture.FIELD_F, "\"sur archivée\""), 200);
    assertThat(storedValue(card, T3Fixture.FIELD_F)).isEqualTo("\"sur archiv\\u00e9e\"");
    assertStatus(t3.addItem(member(), card, "{\"content\":\"Ajout archivée\"}"), 201);
    assertStatus(t3.updateItem(member(), T3Fixture.ITEM_OF_ARCHIVED_CARD, "{\"done\":true}"), 200);
    assertStatus(t3.deleteItem(member(), T3Fixture.ITEM_OF_ARCHIVED_CARD), 204);
    List<String> rows = checklistRows(card);
    assertThat(rows).hasSize(1);
    assertThat(rows.getFirst()).endsWith(":false:Ajout archivée");
  }

  // ------------------------------------------------------------------ champ d'un autre tableau

  @Test
  @DisplayName(
      "SC-CARD-021 (H5) — PUT d'une valeur d'un champ d'un autre tableau : 404 « Champ"
          + " introuvable sur ce tableau. » ; champ inexistant : « Ressource introuvable. » ;"
          + " carte d'un tableau dont l'appelant n'est pas membre : « Ressource introuvable. »"
          + " (accès à la carte d'abord) ; 0 écriture")
  void fieldOfAnotherBoard() {
    Map<String, Object> before = BoardDatabase.dataFingerprint();
    int card = T3Fixture.CARD_BLANK;
    assertError(t3.setRawValue(owner(), card, T3Fixture.FIELD_B, "\"x\""), 404, OTHER_BOARD_FIELD);
    assertError(
        t3.setRawValue(owner(), card, T3Fixture.FIELD_TRASHED_BOARD, "\"x\""),
        404,
        OTHER_BOARD_FIELD);
    assertError(t3.setValue(owner(), card, T3Fixture.FIELD_B, null), 404, OTHER_BOARD_FIELD);
    assertError(t3.setRawValue(owner(), card, T3Fixture.MISSING, "\"x\""), 404, NOT_FOUND);
    // Dora, membre du tableau B, avec un champ du tableau d'Alice.
    assertError(
        t3.setRawValue(dora(), T3Fixture.CARD_B, T3Fixture.FIELD_F, "\"x\""),
        404,
        OTHER_BOARD_FIELD);
    // Carte d'un tableau dont l'appelant n'est pas membre : la carte est vérifiée d'abord.
    Response nadia = t3.setRawValue(nonMember(), card, T3Fixture.FIELD_B, "\"x\"");
    assertError(nadia, 404, NOT_FOUND);
    assertIndistinguishable(
        nadia,
        t3.setRawValue(nonMember(), T3Fixture.MISSING, T3Fixture.FIELD_B, "\"x\""),
        "non-membre, champ d'un autre tableau");
    assertError(
        t3.setRawValue(owner(), T3Fixture.CARD_B, T3Fixture.FIELD_F, "\"x\""), 404, NOT_FOUND);
    // Corps invalide : le champ d'un autre tableau est refusé avant l'analyse du corps.
    assertError(t3.setValue(owner(), card, T3Fixture.FIELD_B, "["), 404, OTHER_BOARD_FIELD);
    assertThat(BoardDatabase.dataFingerprint()).as("aucune écriture").isEqualTo(before);
    assertStatus(t3.setRawValue(owner(), card, T3Fixture.FIELD_F, "\"témoin\""), 200);
  }

  @Test
  @DisplayName(
      "SC-CARD-048 — membre retiré pendant sa session : réponse du non-membre dès la requête"
          + " suivante sur les routes T3")
  void removedMemberGetsNonMemberAnswer() {
    String marc = member2();
    assertStatus(t3.updateItem(marc, T3Fixture.ITEM_ONE, "{\"done\":true}"), 200);
    BoardDatabase.rootExecute(
        "DELETE FROM taskora.board_member WHERE board_id = ? AND user_id = ?",
        T3Fixture.BOARD,
        Fixture.MARC);
    Response after = t3.updateItem(marc, T3Fixture.ITEM_ONE, "{\"done\":false}");
    assertError(after, 404, NOT_FOUND);
    assertIndistinguishable(
        after,
        t3.updateItem(marc, T3Fixture.MISSING, "{\"done\":false}"),
        "membre retiré / élément inexistant");
    assertError(t3.createLabel(marc, T3Fixture.BOARD, "{\"name\":\"x\"}"), 404, BOARD_NOT_FOUND);
  }
}
