package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-019, SC-CARD-022 (et SC-CARD-046 pour la position) — définition des champs personnalisés
 * : création (type par défaut {@code text}, types stricts, {@code name} 80 points de code, options
 * nettoyées comme {@code cleanOptions} de Symfony, {@code showOnCard} booléen E23, position {@code
 * max + 1}) ; modification ({@code type} jamais modifiable, options remplacées, valeurs orphelines
 * conservées) ; suppression (valeurs supprimées par la cascade, aucune activité). {@code
 * custom_field.options} comparé en octets (R5).
 */
class CustomFieldDefinitionIT extends T3ApiTestBase {
  private static final int BOARD = T3Fixture.BOARD;
  private static final String HEX8 = "[0-9a-f]{8}";

  private List<Integer> readFieldIds() {
    List<Integer> out = new ArrayList<>();
    json(get(owner(), "/api/boards/" + BOARD))
        .get("customFields")
        .forEach(f -> out.add(f.get("id").asInt()));
    return out;
  }

  // ------------------------------------------------------------------ création

  @Test
  @DisplayName(
      "SC-CARD-019 — select avec options à nettoyer : libellé blanc ignoré, trim, couleur par"
          + " défaut #94a3b8, id généré [0-9a-f]{8}, clés en trop perdues, ordre conservé ; 201"
          + " {id, name, type, options, showOnCard:true, position:7} ; options stockées selon R5 ;"
          + " aucune activité")
  void createSelectWithCleanedOptions() {
    long activities = activityCount();
    Response r =
        t3.createField(
            member(),
            BOARD,
            "{\"name\":\"  Priorité client \",\"type\":\"select\",\"options\":["
                + "{\"label\":\"  Haute  \",\"color\":\"#ef4444\",\"extra\":1},"
                + "{\"label\":\"   \"},"
                + "{\"id\":\"b\",\"label\":\"Basse / é\"},"
                + "{\"id\":\"\",\"label\":\"Vide\",\"color\":\"\"}]}");
    assertStatus(r, 201);
    JsonNode f = json(r);
    int id = f.get("id").asInt();
    assertThat(f.get("name").asString()).isEqualTo("Priorité client");
    assertThat(f.get("type").asString()).isEqualTo("select");
    assertThat(f.get("showOnCard").asBoolean()).isTrue();
    assertThat(f.get("position").asInt()).isEqualTo(T3Fixture.NEXT_FIELD_POSITION);
    JsonNode options = f.get("options");
    assertThat(options).hasSize(3);
    String generated = options.get(0).get("id").asString();
    assertThat(generated).matches(HEX8);
    assertThat(options.get(0).propertyNames()).containsExactly("id", "label", "color");
    assertThat(options.get(0).get("label").asString()).isEqualTo("Haute");
    assertThat(options.get(0).get("color").asString()).isEqualTo("#ef4444");
    assertThat(options.get(1))
        .isEqualTo(json("{\"id\":\"b\",\"label\":\"Basse / é\",\"color\":\"#94a3b8\"}"));
    assertThat(options.get(2)).isEqualTo(json("{\"id\":\"\",\"label\":\"Vide\",\"color\":\"\"}"));
    assertThat(storedOptions(id))
        .isEqualTo(
            "[{\"id\":\""
                + generated
                + "\",\"label\":\"Haute\",\"color\":\"#ef4444\"},"
                + "{\"id\":\"b\",\"label\":\"Basse \\/ \\u00e9\",\"color\":\"#94a3b8\"},"
                + "{\"id\":\"\",\"label\":\"Vide\",\"color\":\"\"}]");
    Map<String, Object> row = fieldRow(id);
    assertThat(row).containsEntry("name", "Priorité client").containsEntry("type", "select");
    assertThat(((Number) row.get("position")).intValue()).isEqualTo(7);
    assertThat(((Number) row.get("show_on_card")).intValue()).isEqualTo(1);
    assertThat(activityCount()).as("aucune activité").isEqualTo(activities);
    assertThat(BoardDatabase.outboxCount()).isZero();
    assertThat(readFieldIds()).endsWith(id);
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — type absent ou null → text ; options absentes → [] stocké \"[]\" ; options"
          + " gardées quel que soit le type (parité)")
  void defaultsAndOptionsKeptForAnyType() {
    Response absent = t3.createField(owner(), BOARD, "{\"name\":\"Libre\"}");
    assertStatus(absent, 201);
    assertThat(json(absent).get("type").asString()).isEqualTo("text");
    assertThat(json(absent).get("options")).isEmpty();
    assertThat(storedOptions(json(absent).get("id").asInt())).isEqualTo("[]");
    Response nul = t3.createField(owner(), BOARD, "{\"name\":\"Libre 2\",\"type\":null}");
    assertStatus(nul, 201);
    assertThat(json(nul).get("type").asString()).isEqualTo("text");
    Response number =
        t3.createField(
            owner(),
            BOARD,
            "{\"name\":\"Nombre\",\"type\":\"number\",\"options\":[{\"id\":\"x\",\"label\":\"X\"}]}");
    assertStatus(number, 201);
    assertThat(json(number).get("options"))
        .isEqualTo(json("[{\"id\":\"x\",\"label\":\"X\",\"color\":\"#94a3b8\"}]"));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"text", "number", "date", "checkbox", "select", "url"})
  @DisplayName("SC-CARD-019 — chacun des 6 types est accepté tel quel")
  void everyType(String type) {
    Response r =
        t3.createField(owner(), BOARD, "{\"name\":\"T\",\"type\":" + jsonString(type) + "}");
    assertStatus(r, 201);
    assertThat(json(r).get("type").asString()).isEqualTo(type);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "\"json\"",
        "\"Text\"",
        "\" text\"",
        "\"\"",
        "1",
        "true",
        "[\"text\"]",
        "{\"t\":1}"
      })
  @DisplayName(
      "SC-CARD-019 / SC-CARD-050 — type hors des 6 (égalité stricte, non-chaîne comprise) → 400"
          + " « Type de champ invalide. », aucune écriture")
  void badType(String raw) {
    assertNoWrites(() ->
        assertError(
            t3.createField(owner(), BOARD, "{\"name\":\"x\",\"type\":" + raw + "}"),
            400,
            "Type de champ invalide."));
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — type contrôlé AVANT name (ordre de Symfony) : type invalide et name vide →"
          + " « Type de champ invalide. »")
  void typeBeforeName() {
    assertError(
        t3.createField(owner(), BOARD, "{\"name\":\"\",\"type\":\"json\"}"),
        400,
        "Type de champ invalide.");
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — name : trim de PHP, 100 points de code → 80 (emoji entier) ; vide, absent,"
          + " null → 400 obligatoire ; non chaîne → 400 E22")
  void name() {
    String hundred = "😀".repeat(50) + "n".repeat(50);
    Response r =
        t3.createField(owner(), BOARD, "{\"name\":" + jsonString(" " + hundred + "\t") + "}");
    assertStatus(r, 201);
    assertThat(json(r).get("name").asString()).isEqualTo("😀".repeat(50) + "n".repeat(30));
    assertNoWrites(() -> {
      for (String body : List.of("{}", "{\"name\":null}", "{\"name\":\" \\n \"}")) {
        assertError(
            t3.createField(owner(), BOARD, body), 400, "Le champ \"name\" est obligatoire.");
      }
      assertError(
          t3.createField(owner(), BOARD, "{\"name\":3}"),
          400,
          "Le champ \"name\" doit être une chaîne de caractères.");
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-019 / SC-CARD-050 (E23) — showOnCard false → false ; \"true\", 1, null → 400"
          + " « Le champ \"showOnCard\" doit être un booléen. », aucune écriture")
  void showOnCard() {
    Response hidden = t3.createField(owner(), BOARD, "{\"name\":\"Caché\",\"showOnCard\":false}");
    assertStatus(hidden, 201);
    assertThat(json(hidden).get("showOnCard").asBoolean()).isFalse();
    assertThat(((Number) fieldRow(json(hidden).get("id").asInt()).get("show_on_card")).intValue())
        .isZero();
    assertNoWrites(() -> {
      for (String raw : List.of("\"true\"", "1", "null", "\"\"")) {
        assertError(
            t3.createField(owner(), BOARD, "{\"name\":\"x\",\"showOnCard\":" + raw + "}"),
            400,
            "Le champ \"showOnCard\" doit être un booléen.");
      }
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-019 / SC-CARD-050 (E22, H3) — options non tableau, élément non objet, id, label ou"
          + " color d'option non chaîne → 400 (messages du contrat), aucune écriture")
  void optionTypeErrors() {
    Map<String, String> cases =
        Map.of(
            "{\"name\":\"x\",\"options\":\"a\"}", "Le champ \"options\" doit être un tableau.",
            "{\"name\":\"x\",\"options\":{\"a\":{\"label\":\"A\"}}}",
                "Le champ \"options\" doit être un tableau.",
            "{\"name\":\"x\",\"options\":[\"A\"]}", "Chaque option doit être un objet.",
            "{\"name\":\"x\",\"options\":[{\"id\":7,\"label\":\"A\"}]}",
                "Le champ \"options.id\" doit être une chaîne de caractères.",
            "{\"name\":\"x\",\"options\":[{\"label\":7}]}",
                "Le champ \"options.label\" doit être une chaîne de caractères.",
            "{\"name\":\"x\",\"options\":[{\"label\":\"A\",\"color\":[]}]}",
                "Le champ \"options.color\" doit être une chaîne de caractères.");
    assertNoWrites(() ->
        cases.forEach(
            (body, message) -> assertError(t3.createField(owner(), BOARD, body), 400, message)));
  }

  @Test
  @DisplayName(
      "SC-CARD-046 (E25 corrigé) — après suppression du champ en position 6, nouveau champ en 6"
          + " (max 5 + 1 ; Symfony : 7, le nombre de champs) ; lecture du tableau par (position,"
          + " id), doublon hérité en position 5 départagé par id")
  void positionIsMaxPlusOne() {
    assertThat(readFieldIds()).containsExactlyElementsOf(T3Fixture.FIELDS_IN_ORDER);
    assertStatus(t3.deleteField(owner(), T3Fixture.FIELD_TEXT), 204);
    Response r = t3.createField(owner(), BOARD, "{\"name\":\"Après suppression\"}");
    assertStatus(r, 201);
    assertThat(json(r).get("position").asInt()).isEqualTo(6);
    List<Integer> expected = new ArrayList<>(T3Fixture.FIELDS_IN_ORDER);
    expected.remove(Integer.valueOf(T3Fixture.FIELD_TEXT));
    expected.add(json(r).get("id").asInt());
    assertThat(readFieldIds()).containsExactlyElementsOf(expected);
    Response first = t3.createField(eve(), T3Fixture.BOARD_B, "{\"name\":\"Second B\"}");
    assertStatus(first, 201);
    assertThat(json(first).get("position").asInt()).isEqualTo(1);
  }

  // ------------------------------------------------------------------ modification

  @Test
  @DisplayName(
      "SC-CARD-019 — PATCH {type:\"number\"} sur un champ text : type ignoré (jamais modifiable),"
          + " 200, rien n'est écrit ; name, options, showOnCard null → ignorés")
  void typeIsNeverModified() {
    assertNoWrites(() -> {
      Response r = t3.updateField(owner(), T3Fixture.FIELD_TEXT, "{\"type\":\"number\"}");
      assertStatus(r, 200);
      assertThat(json(r).get("type").asString()).isEqualTo("text");
      assertStatus(
          t3.updateField(
              owner(), T3Fixture.FIELD_TEXT, "{\"type\":42,\"name\":null,\"options\":null}"),
          200);
      assertStatus(t3.updateField(owner(), T3Fixture.FIELD_TEXT, "{}"), 200);
    });
    assertThat(fieldRow(T3Fixture.FIELD_TEXT))
        .containsEntry("type", "text")
        .containsEntry("name", "Commentaire");
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — PATCH {name, showOnCard, options} → 200, champ relu (options nettoyées,"
          + " stockées selon R5) ; showOnCard null → 400 E23 sans écriture ; aucune activité")
  void update() {
    long activities = activityCount();
    Response r =
        t3.updateField(
            admin(),
            T3Fixture.FIELD_SELECT_NON_ASCII,
            "{\"name\":\" Région FR \",\"showOnCard\":false,"
                + "\"options\":[{\"id\":\"rég\",\"label\":\" Île-de-France \"},{\"id\":\"漢\",\"label\":\"漢字\"},{\"label\":\"\"}]}");
    assertStatus(r, 200);
    JsonNode f = json(r);
    assertThat(f.get("name").asString()).isEqualTo("Région FR");
    assertThat(f.get("showOnCard").asBoolean()).isFalse();
    assertThat(f.get("type").asString()).isEqualTo("select");
    assertThat(f.get("position").asInt()).isEqualTo(5);
    assertThat(storedOptions(T3Fixture.FIELD_SELECT_NON_ASCII))
        .isEqualTo(
            "[{\"id\":\"r\\u00e9g\",\"label\":\"\\u00cele-de-France\",\"color\":\"#94a3b8\"},"
                + "{\"id\":\"\\u6f22\",\"label\":\"\\u6f22\\u5b57\",\"color\":\"#94a3b8\"}]");
    assertThat(activityCount()).isEqualTo(activities);
    assertNoWrites(() ->
        assertError(
            t3.updateField(
                owner(), T3Fixture.FIELD_SELECT_NON_ASCII, "{\"name\":\"Ok\",\"showOnCard\":null}"),
            400,
            "Le champ \"showOnCard\" doit être un booléen."));
  }

  @Test
  @DisplayName(
      "SC-CARD-022 — retrait d'une option portée par une valeur : valeurs inchangées (octets),"
          + " valeur orpheline relue par son id ; la valeur orpheline n'est plus posable (Option"
          + " inconnue.) ; options [] → \"[]\"")
  void removingAnOptionKeepsValues() {
    String before1 = storedValue(T3Fixture.CARD_1, T3Fixture.FIELD_SELECT);
    assertThat(before1).isEqualTo("\"a1b2c3d4\"");
    Response r =
        t3.updateField(
            owner(),
            T3Fixture.FIELD_SELECT,
            "{\"options\":[{\"id\":\"dup\",\"label\":\"Premier\"}]}");
    assertStatus(r, 200);
    assertThat(storedValue(T3Fixture.CARD_1, T3Fixture.FIELD_SELECT)).isEqualTo(before1);
    assertThat(storedValue(T3Fixture.CARD_LEGACY_VALUES, T3Fixture.FIELD_SELECT))
        .isEqualTo("\"zz9\"");
    JsonNode detail = json(t2.getCard(owner(), T3Fixture.CARD_1));
    assertThat(detail.get("customValues").get(String.valueOf(T3Fixture.FIELD_SELECT)).asString())
        .isEqualTo("a1b2c3d4");
    JsonNode legacy = json(t2.getCard(owner(), T3Fixture.CARD_LEGACY_VALUES));
    assertThat(legacy.get("customValues").get(String.valueOf(T3Fixture.FIELD_SELECT)).asString())
        .isEqualTo("zz9");
    assertError(
        t3.setRawValue(owner(), T3Fixture.CARD_BLANK, T3Fixture.FIELD_SELECT, "\"a1b2c3d4\""),
        400,
        "Option inconnue.");
    assertStatus(t3.updateField(owner(), T3Fixture.FIELD_SELECT, "{\"options\":[]}"), 200);
    assertThat(storedOptions(T3Fixture.FIELD_SELECT)).isEqualTo("[]");
    assertThat(storedValue(T3Fixture.CARD_1, T3Fixture.FIELD_SELECT)).isEqualTo(before1);
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — PATCH name vide → 400 obligatoire, options invalides → 400, sans écriture"
          + " partielle (le name valide envoyé avec n'est pas écrit)")
  void updateRefusalsWriteNothing() {
    assertNoWrites(() -> {
      assertError(
          t3.updateField(owner(), T3Fixture.FIELD_F, "{\"name\":\"\"}"),
          400,
          "Le champ \"name\" est obligatoire.");
      assertError(
          t3.updateField(owner(), T3Fixture.FIELD_F, "{\"name\":\"Ok\",\"options\":[1]}"),
          400,
          "Chaque option doit être un objet.");
      assertError(
          t3.updateField(owner(), T3Fixture.FIELD_F, "{\"name\":\"Ok\",\"options\":true}"),
          400,
          "Le champ \"options\" doit être un tableau.");
    });
  }

  // ------------------------------------------------------------------ suppression

  @Test
  @DisplayName(
      "SC-CARD-022 — DELETE du champ F porté par 10 cartes → 204 ; ses 10 valeurs supprimées"
          + " (cascade), les autres valeurs intactes ; aucune activité ; plus lu dans le tableau ni"
          + " dans customValues")
  void delete() {
    long activities = activityCount();
    long otherValues =
        count(
            "SELECT COUNT(*) FROM taskora.custom_field_value WHERE field_id <> ?",
            T3Fixture.FIELD_F);
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.custom_field_value WHERE field_id = ?",
                T3Fixture.FIELD_F))
        .isEqualTo(10);
    Response r = t3.deleteField(member(), T3Fixture.FIELD_F);
    assertStatus(r, 204);
    assertThat(r.asString()).isEmpty();
    assertThat(count("SELECT COUNT(*) FROM taskora.custom_field WHERE id = ?", T3Fixture.FIELD_F))
        .isZero();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.custom_field_value WHERE field_id = ?",
                T3Fixture.FIELD_F))
        .isZero();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.custom_field_value WHERE field_id <> ?",
                T3Fixture.FIELD_F))
        .isEqualTo(otherValues);
    assertThat(activityCount()).isEqualTo(activities);
    assertThat(readFieldIds()).doesNotContain(T3Fixture.FIELD_F);
    JsonNode detail = json(t2.getCard(owner(), T3Fixture.CARD_1));
    assertThat(detail.get("customValues").has(String.valueOf(T3Fixture.FIELD_F))).isFalse();
    assertError(t3.deleteField(member(), T3Fixture.FIELD_F), 404, "Ressource introuvable.");
    assertError(
        t3.setRawValue(owner(), T3Fixture.CARD_1, T3Fixture.FIELD_F, "\"x\""),
        404,
        "Ressource introuvable.");
  }
}
