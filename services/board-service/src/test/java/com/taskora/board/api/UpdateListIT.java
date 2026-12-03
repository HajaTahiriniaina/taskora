package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-LIST-002 (+ E22, U13) — {@code PATCH /api/lists/{id}}. Liste « En cours » (2202) : position 1,
 * couleur {@code #6366f1}, 28 cartes ouvertes.
 */
class UpdateListIT extends LotATestBase {
  private static final int LIST = T2Fixture.LIST_FILTERS;

  private String color() {
    return scalar("SELECT color FROM taskora.board_list WHERE id = ?", LIST);
  }

  private String title() {
    return scalar("SELECT title FROM taskora.board_list WHERE id = ?", LIST);
  }

  @Test
  @DisplayName(
      "SC-LIST-002 — PATCH {title:\"En test\", color:\"#22c55e\"} : 200, titre et couleur à jour, cardCount exact (28), persistés")
  void renamesAndColors() {
    long activities = T2Sql.activityTotal();

    Response r = t2.updateList(owner(), LIST, "{\"title\":\"En test\",\"color\":\"#22c55e\"}");

    assertStatus(r, 200);
    JsonNode list = json(r);
    assertThat(list.get("id").asInt()).isEqualTo(LIST);
    assertThat(list.get("title").asString()).isEqualTo("En test");
    assertThat(list.get("color").asString()).isEqualTo("#22c55e");
    assertThat(list.get("position").asInt()).isEqualTo(1);
    assertThat(list.get("archivedAt").isNull()).isTrue();
    assertThat(list.get("cardCount").asInt()).isEqualTo(T2Fixture.FILTER_CARDS.size());
    assertThat(title()).isEqualTo("En test");
    assertThat(color()).isEqualTo("#22c55e");
    assertThat(T2Sql.activityTotal()).as("aucune activité").isEqualTo(activities);
  }

  @Test
  @DisplayName(
      "SC-LIST-002 — champs absents : inchangés ; titre seul garde la couleur, couleur seule garde le titre")
  void absentFieldsAreUnchanged() {
    assertStatus(t2.updateList(owner(), LIST, "{\"title\":\"Titre seul\"}"), 200);
    assertThat(title()).isEqualTo("Titre seul");
    assertThat(color()).isEqualTo("#6366f1");

    assertStatus(t2.updateList(owner(), LIST, "{\"color\":\"#000000\"}"), 200);
    assertThat(title()).isEqualTo("Titre seul");
    assertThat(color()).isEqualTo("#000000");

    assertNoWrites(() -> assertStatus(t2.updateList(owner(), LIST, "{}"), 200));
  }

  @Test
  @DisplayName("SC-LIST-002 — color \"\", \"0\" ou null → null (valeur falsy de PHP)")
  void falsyColorBecomesNull() {
    for (String falsy : new String[] {"\"\"", "\"0\"", "null"}) {
      assertStatus(t2.updateList(owner(), LIST, "{\"color\":\"#22c55e\"}"), 200);
      Response r = t2.updateList(owner(), LIST, "{\"color\":" + falsy + "}");
      assertStatus(r, 200);
      assertThat(json(r).get("color").isNull()).as("color %s", falsy).isTrue();
      assertThat(color()).as("color %s", falsy).isNull();
    }
  }

  @Test
  @DisplayName(
      "SC-LIST-002 — title vide ou blanc : 400 Le champ \"title\" est obligatoire., aucune écriture")
  void emptyTitleIsRefused() {
    assertNoWrites(() -> {
      assertError(
          t2.updateList(owner(), LIST, "{\"title\":\"\"}"),
          400,
          "Le champ \"title\" est obligatoire.");
      assertError(
          t2.updateList(owner(), LIST, "{\"title\":\"  \"}"),
          400,
          "Le champ \"title\" est obligatoire.");
    });
  }

  @Test
  @DisplayName("SC-LIST-002 — titre de 200 caractères tronqué à 160, titre trimé")
  void titleIsTruncatedAndTrimmed() {
    JsonNode r =
        json(t2.updateList(owner(), LIST, T2Requests.body("title", "  " + "é".repeat(200))));
    assertThat(r.get("title").asString()).isEqualTo("é".repeat(160));
  }

  @Test
  @DisplayName(
      "SC-LIST-002 — E22 : title non chaîne → 400 Le champ \"title\" doit être une chaîne de caractères.")
  void nonStringTitleIsRefused() {
    assertNoWrites(() ->
        assertError(
            t2.updateList(owner(), LIST, "{\"title\":42}"),
            400,
            "Le champ \"title\" doit être une chaîne de caractères."));
  }

  @Test
  @DisplayName(
      "SC-LIST-002 — E22 : color non chaîne (12) → 400 Le champ \"color\" doit être une chaîne de caractères.")
  void nonStringColorIsRefused() {
    assertNoWrites(() -> {
      String message = "Le champ \"color\" doit être une chaîne de caractères.";
      assertError(t2.updateList(owner(), LIST, "{\"color\":12}"), 400, message);
      assertError(t2.updateList(owner(), LIST, "{\"color\":true}"), 400, message);
      assertError(t2.updateList(owner(), LIST, "{\"color\":[\"#fff\"]}"), 400, message);
    });
  }

  @Test
  @DisplayName(
      "SC-LIST-002 — E22 : color de plus de 20 caractères → 400 Couleur invalide. ; 20 caractères acceptés")
  void tooLongColorIsRefused() {
    assertNoWrites(() ->
        assertError(
            t2.updateList(owner(), LIST, T2Requests.body("color", "#".repeat(21))),
            400,
            "Couleur invalide."));

    Response r = t2.updateList(owner(), LIST, T2Requests.body("color", "#".repeat(20)));
    assertStatus(r, 200);
    assertThat(json(r).get("color").asString()).isEqualTo("#".repeat(20));
  }

  @Test
  @DisplayName(
      "SC-LIST-002 / SC-CARD-043 — une erreur de color n'écrit pas le title envoyé avec (jamais d'écriture partielle)")
  void noPartialWrite() {
    assertNoWrites(() -> {
      assertError(
          t2.updateList(owner(), LIST, "{\"title\":\"Nouveau\",\"color\":12}"),
          400,
          "Le champ \"color\" doit être une chaîne de caractères.");
      assertError(
          t2.updateList(
              owner(), LIST, T2Requests.body("title", "Nouveau", "color", "#".repeat(30))),
          400,
          "Couleur invalide.");
    });
    assertThat(title()).isEqualTo("En cours");
  }

  @Test
  @DisplayName("SC-LIST-002 — U13 : JSON invalide ou corps non objet → 400 JSON invalide.")
  void invalidJsonIsRefused() {
    assertNoWrites(() -> {
      assertError(t2.updateList(owner(), LIST, "{"), 400, "JSON invalide.");
      assertError(t2.updateList(owner(), LIST, "[1]"), 400, "JSON invalide.");
      assertError(t2.updateList(owner(), LIST, "\"x\""), 400, "JSON invalide.");
    });
  }

  @Test
  @DisplayName(
      "SC-LIST-002 — une liste archivée se renomme ; cardCount = cartes ouvertes seulement (2)")
  void archivedListCanBeRenamed() {
    Response r =
        t2.updateList(owner(), T2Fixture.LIST_ARCHIVED, "{\"title\":\"Archive renommée\"}");

    assertStatus(r, 200);
    JsonNode list = json(r);
    assertThat(list.get("title").asString()).isEqualTo("Archive renommée");
    assertThat(list.get("archivedAt").isNull()).isFalse();
    assertThat(list.get("cardCount").asInt())
        .as("3310 et 3311 ouvertes, 3312 archivée")
        .isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-LIST-002 / 008 — non-membre ou liste d'un autre tableau : 404 Ressource introuvable., aucune écriture, accès avant le corps")
  void nonMemberIsRefused() {
    // Témoin : la route répond pour un appelant légitime (sans lui, un 404 de route absente
    // suffirait).
    assertStatus(t2.updateList(owner(), LIST, "{\"title\":\"Témoin\"}"), 200);
    assertNoWrites(() -> {
      assertError(
          t2.updateList(nonMember(), LIST, "{\"title\":\"Intrus\"}"),
          404,
          "Ressource introuvable.");
      assertError(t2.updateList(nonMember(), LIST, "{"), 404, "Ressource introuvable.");
      assertError(
          t2.updateList(owner(), T2Fixture.LIST_B_OPEN, "{\"title\":\"Autre\"}"),
          404,
          "Ressource introuvable.");
      assertError(
          t2.updateList(owner(), 99_999, "{\"title\":\"Inexistante\"}"),
          404,
          "Ressource introuvable.");
    });
  }
}
