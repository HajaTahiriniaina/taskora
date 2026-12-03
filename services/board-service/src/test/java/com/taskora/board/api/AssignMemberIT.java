package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T2Actor;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-009 (assigner et désassigner : bascule, activités, E28 : utilisateur inexistant ≡ non
 * membre → 400, même message). Les notifications {@code card_assigned} (destinataires, texte,
 * livraison) sont vérifiées par {@code CardNotificationOutboxIT}. La course contre le retrait d'un
 * membre est dans {@code RemoveVsRealAssignConcurrencyIT}.
 */
class AssignMemberIT extends T2ApiTestBase {
  private static final String NOT_MEMBER = "Cet utilisateur n'est pas membre du tableau.";
  private static final int CARD = T2Fixture.CARD_C; // 3003 : aucun assigné
  private static final int CARD_WITH_CARLA = T2Fixture.CARD_DETAIL; // 3001 : Carla

  @Test
  @DisplayName(
      "SC-CARD-009 — Alice assigne Marc puis le renvoie : assigné (member_added), puis désassigné (member_removed), fiche mise à jour")
  void toggle() {
    long before = LotBCards.lastActivityId();
    Response added = t2.toggleAssignee(owner(), CARD, T2Fixture.MEMBER_2);
    assertStatus(added, 200);
    JsonNode card = json(added);
    assertThat(card.get("id").asInt()).isEqualTo(CARD);
    assertThat(card.get("assignees")).hasSize(1);
    assertThat(card.get("assignees").get(0)).isEqualTo(LotBCards.user(4));
    assertThat(LotBCards.assigneeIds(CARD)).containsExactly(4);
    assertThat(outbox("symfony-notifications")).as("une notification card_assigned").hasSize(1);

    Response removed = t2.toggleAssignee(owner(), CARD, T2Fixture.MEMBER_2);
    assertStatus(removed, 200);
    assertThat(json(removed).get("assignees")).isEmpty();
    assertThat(LotBCards.assigneeIds(CARD)).isEmpty();
    assertThat(outbox("symfony-notifications")).as("désassigner ne notifie personne").hasSize(1);

    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(2);
    LotBCards.assertEntry(entries.getFirst(), "member_added", "{\"name\":\"Marc Membre\"}", 1);
    LotBCards.assertEntry(entries.get(1), "member_removed", "{\"name\":\"Marc Membre\"}", 1);
  }

  @Test
  @DisplayName(
      "SC-CARD-009 — s'assigner soi-même : assigné, activité member_added, aucune notification (jamais l'acteur)")
  void selfAssignment() {
    long before = LotBCards.lastActivityId();
    Response r = t2.toggleAssignee(owner(), CARD, T2Fixture.OWNER);
    assertStatus(r, 200);
    assertThat(LotBCards.idsOf(json(r).get("assignees"))).containsExactly(1);
    assertThat(LotBCards.typesSince(before, CARD)).containsExactly("member_added");
    assertThat(outbox()).as("aucune notification : le seul destinataire serait l'acteur").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-009 — assignés triés par id dans la fiche, quel que soit l'ordre des assignations")
  void assigneesAreSortedById() {
    assertStatus(t2.toggleAssignee(owner(), CARD_WITH_CARLA, T2Fixture.MEMBER_2), 200);
    Response r = t2.toggleAssignee(owner(), CARD_WITH_CARLA, T2Fixture.OWNER);
    assertStatus(r, 200);
    assertThat(LotBCards.idsOf(json(r).get("assignees"))).containsExactly(1, 3, 4);
    assertThat(LotBCards.assigneeIds(CARD_WITH_CARLA)).containsExactly(1, 3, 4);
    Response removed = t2.toggleAssignee(owner(), CARD_WITH_CARLA, T2Fixture.MEMBER);
    assertThat(LotBCards.idsOf(json(removed).get("assignees"))).containsExactly(1, 4);
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(
      value = T2Actor.class,
      names = {"OWNER", "ADMIN", "MEMBER", "MEMBER_2"})
  @DisplayName(
      "SC-CARD-009 — tout membre peut assigner ; l'acteur de l'historique et du message est l'appelant")
  void anyMemberCanAssign(T2Actor actor) {
    long before = LotBCards.lastActivityId();
    assertStatus(t2.toggleAssignee(token(actor), CARD, T2Fixture.ADMIN), 200);
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, CARD).getFirst(),
        "member_added",
        "{\"name\":\"Bruno Admin\"}",
        actor.userId());
  }

  static Stream<Arguments> phpIntegerConversions() {
    return Stream.of(
        Arguments.of("{\"userId\":4}", 4),
        Arguments.of("{\"userId\":\"4\"}", 4),
        Arguments.of("{\"userId\":\" 4\"}", 4),
        Arguments.of("{\"userId\":\"4abc\"}", 4),
        Arguments.of("{\"userId\":4.9}", 4),
        Arguments.of("{\"userId\":\"4.9\"}", 4),
        Arguments.of("{\"userId\":\"4e0\"}", 4),
        Arguments.of("{\"userId\":true}", 1),
        Arguments.of("{\"userId\":[2]}", 1),
        Arguments.of("{\"userId\":{\"a\":1}}", 1));
  }

  @ParameterizedTest(name = "{0} → compte {1}")
  @MethodSource("phpIntegerConversions")
  @DisplayName(
      "SC-CARD-009 — userId converti comme (int) de PHP : \"4abc\" → 4, 4.9 → 4, true → 1, tableau non vide → 1")
  void userIdIsConvertedLikePhp(String requestBody, int expectedUser) {
    Response r = t2.toggleAssignee(owner(), CARD, requestBody);
    assertStatus(r, 200);
    assertThat(LotBCards.assigneeIds(CARD)).containsExactly(expectedUser);
  }

  static Stream<String> notMembers() {
    return Stream.of(
        "{\"userId\":5}", // existe, pas membre (Nadia)
        "{\"userId\":6}", // existe, membre d'un autre tableau seulement (Dora)
        "{\"userId\":7}", // Ève, owner du tableau B
        "{\"userId\":9999}", // n'existe pas
        "{\"userId\":0}",
        "{\"userId\":-1}",
        "{\"userId\":2147483648}",
        "{\"userId\":99999999999999999999}",
        "{\"userId\":\"abc\"}",
        "{\"userId\":null}",
        "{\"userId\":false}",
        "{\"userId\":[]}",
        "{\"userId\":{}}",
        "{\"autre\":1}",
        "{}");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("notMembers")
  @DisplayName(
      "SC-CARD-009 — utilisateur non membre ou inexistant → 400 « Cet utilisateur n'est pas membre du tableau. » (E28), aucune écriture, aucune notification")
  void notAMemberIsRefused(String requestBody) {
    assertNoWrites(
        () -> assertError(t2.toggleAssignee(owner(), CARD, requestBody), 400, NOT_MEMBER));
  }

  @Test
  @DisplayName(
      "SC-CARD-009 — E28 : un compte existant non membre et un compte inexistant reçoivent la même réponse (statut, corps, en-têtes)")
  void missingUserIsIndistinguishableFromNonMember() {
    Response existing = t2.toggleAssignee(owner(), CARD, T2Fixture.NON_MEMBER);
    Response missing = t2.toggleAssignee(owner(), CARD, 9999);
    assertError(existing, 400, NOT_MEMBER);
    assertIndistinguishable(existing, missing, "non membre existant et utilisateur inexistant");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"[]", "[1]", "\"x\"", "42", "true", "null", "{", "pas du json"})
  @DisplayName(
      "SC-CARD-009 — corps qui n'est pas un objet JSON → 400 « JSON invalide. » (U13), aucune écriture")
  void bodyMustBeAnObject(String requestBody) {
    assertNoWrites(
        () -> assertError(t2.toggleAssignee(owner(), CARD, requestBody), 400, "JSON invalide."));
  }

  @Test
  @DisplayName(
      "SC-CARD-009 — carte d'un autre tableau, inexistante, ou appelant non membre : 404 indiscernables, aucune écriture ; carte dans la corbeille : 404 corbeille")
  void accessIsCheckedBeforeTheBody() {
    assertNoWrites(() -> {
      Response foreign = t2.toggleAssignee(owner(), T2Fixture.CARD_B_1, T2Fixture.OWNER);
      assertError(foreign, 404, "Ressource introuvable.");
      assertIndistinguishable(
          foreign,
          t2.toggleAssignee(owner(), 99999, T2Fixture.OWNER),
          "autre tableau / inexistante");
      Response outsider = t2.toggleAssignee(nonMember(), CARD, T2Fixture.OWNER);
      assertError(outsider, 404, "Ressource introuvable.");
      assertIndistinguishable(
          outsider,
          t2.toggleAssignee(nonMember(), 99999, T2Fixture.OWNER),
          "non-membre / inexistante");
      assertError(
          t2.toggleAssignee(nonMember(), CARD, "pas du json"), 404, "Ressource introuvable.");
      assertError(
          t2.toggleAssignee(owner(), "abc", T2Fixture.OWNER), 404, "Ressource introuvable.");
      assertError(
          t2.toggleAssignee(owner(), T2Fixture.CARD_TRASHED, T2Fixture.OWNER),
          404,
          "Cet élément est dans la corbeille.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-009 — carte archivée : l'assignation fonctionne (200) comme toute modification")
  void archivedCardCanBeAssigned() {
    Response r = t2.toggleAssignee(owner(), T2Fixture.CARD_ARCHIVED_1, T2Fixture.MEMBER);
    assertStatus(r, 200);
    assertThat(LotBCards.assigneeIds(T2Fixture.CARD_ARCHIVED_1)).containsExactly(3);
    assertThat(json(r).get("position").asInt()).isEqualTo(-1);
  }

  @Test
  @DisplayName(
      "SC-CARD-009 — jamais d'assigné non membre (V5) après une série d'assignations et de refus")
  void invariantsHold() {
    t2.toggleAssignee(owner(), CARD, T2Fixture.MEMBER_2);
    t2.toggleAssignee(owner(), CARD, T2Fixture.NON_MEMBER);
    t2.toggleAssignee(owner(), CARD, 9999);
    t2.toggleAssignee(owner(), CARD, T2Fixture.ADMIN);
    assertInvariantsExceptBigList();
  }
}
