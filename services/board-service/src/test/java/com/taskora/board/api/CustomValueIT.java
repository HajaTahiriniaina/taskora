package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.domain.model.CustomValueNormalizationTest;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import com.taskora.board.support.T3Oracle;
import com.taskora.board.support.T3Oracle.ValueCase;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-020, SC-CARD-044 — {@code PUT /cards/{id}/custom-fields/{fieldId}} de bout en bout :
 * chaque entrée NON divergente et non volatile de l'oracle PHP ({@code t3-values.json}) passe par
 * l'API et produit les octets stockés, l'entrée d'historique (octets) et le statut de Symfony ;
 * valeurs héritées écrites par Symfony relues et filtrées ({@code cf[…]}) ; {@code field_set} et
 * {@code field_cleared} exacts ; réponse = fiche complète de la carte ; jamais de 5xx.
 */
class CustomValueIT extends T3ApiTestBase {
  private static final int CARD = T3Fixture.CARD_BLANK;

  /** Champs de l'oracle (nom {@link T3Oracle#fieldName()}), un par type, sur le tableau T3. */
  private static final Map<String, Integer> ORACLE_FIELDS = new LinkedHashMap<>();

  static {
    String[] types = {"text", "number", "date", "checkbox", "select", "url"};
    for (int i = 0; i < types.length; i++) {
      ORACLE_FIELDS.put(types[i], 41901 + i);
    }
  }

  private static void insertOracleFields() {
    int position = 10;
    for (Map.Entry<String, Integer> e : ORACLE_FIELDS.entrySet()) {
      String options =
          "select".equals(e.getKey()) ? T3Oracle.values().get("selectOptions").toString() : "[]";
      BoardDatabase.rootExecute(
          "INSERT INTO taskora.custom_field (id, name, type, options, show_on_card, position,"
              + " board_id) VALUES (?, ?, ?, ?, 1, ?, ?)",
          e.getValue(),
          T3Oracle.fieldName(),
          e.getKey(),
          options,
          position++,
          T3Fixture.BOARD);
    }
  }

  static Stream<Arguments> oracleCases() {
    List<Arguments> out = new ArrayList<>();
    for (ValueCase c : T3Oracle.valueCases()) {
      if (!c.volatileEntry()
          && !CustomValueNormalizationTest.DIVERGENT_ENTRIES.containsKey(c.id())) {
        out.add(Arguments.of(c.id(), c));
      }
    }
    return out.stream();
  }

  private static JsonNode customValue(Response r, int field) {
    return json(r).get("customValues").get(String.valueOf(field));
  }

  // ------------------------------------------------------------------ oracle, de bout en bout

  @ParameterizedTest(name = "{0}")
  @MethodSource("oracleCases")
  @DisplayName(
      "SC-CARD-044 — entrée de l'oracle PHP par l'API sur une carte sans valeur : même statut et"
          + " même message ; octets stockés et activity.data identiques à Symfony ; effacement sans"
          + " valeur → aucune écriture (E26) ; jamais de 5xx")
  void oracleEntryThroughApi(String id, ValueCase c) {
    insertOracleFields();
    int field = ORACLE_FIELDS.get(c.type());
    long before = LotBCards.lastActivityId();
    Map<String, Object> fingerprint = BoardDatabase.dataFingerprint();
    Response r = t3.setValue(owner(), CARD, field, c.body());
    assertThat(r.statusCode()).as("%s : jamais de 5xx", id).isLessThan(500);
    switch (c.status()) {
      case "set" -> {
        assertStatus(r, 200);
        assertThat(json(r).get("id").asInt()).isEqualTo(CARD);
        assertThat(storedValue(CARD, field)).as("%s : octets stockés", id).isEqualTo(c.stored());
        List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
        assertThat(entries).as("%s : une entrée", id).hasSize(1);
        LotBCards.assertEntry(entries.getFirst(), "field_set", c.activityData(), Fixture.ALICE);
        assertThat(customValue(r, field)).as("%s : valeur dans la fiche", id).isNotNull();
      }
      case "clear" -> {
        assertStatus(r, 200);
        assertThat(valueRows(CARD, field)).isZero();
        assertThat(BoardDatabase.dataFingerprint())
            .as("%s : effacer une valeur absente n'écrit rien (E26)", id)
            .isEqualTo(fingerprint);
      }
      default -> {
        assertThat(c.status()).as("%s : statut de l'oracle", id).startsWith("400:");
        assertError(r, 400, c.status().substring("400:".length()));
        assertThat(BoardDatabase.dataFingerprint())
            .as("%s : aucune écriture", id)
            .isEqualTo(fingerprint);
      }
    }
  }

  // ------------------------------------------------------------------ cas nommés

  @Test
  @DisplayName(
      "SC-CARD-020 — number \"12.50\" → 200, fiche complète de la carte (même corps que GET"
          + " /cards/{id}), stocké 12.5, field_set {\"field\":\"Estimation\",\"value\":\"12.5\"}")
  void numberAndFullCardDetail() {
    long before = LotBCards.lastActivityId();
    Response r = t3.setRawValue(member(), CARD, T3Fixture.FIELD_NUMBER, "\"12.50\"");
    assertStatus(r, 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_NUMBER)).isEqualTo("12.5");
    assertThat(customValue(r, T3Fixture.FIELD_NUMBER).decimalValue()).isEqualByComparingTo("12.5");
    assertThat(json(r)).isEqualTo(json(t2.getCard(member(), CARD)));
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(),
        "field_set",
        "{\"field\":\"Estimation\",\"value\":\"12.5\"}",
        Fixture.CARLA);
  }

  @Test
  @DisplayName(
      "SC-CARD-020 (R5) — \"1e3\" → stocké 1000.0 (zéro fractionnaire conservé), affiché \"1000\""
          + " ; 1e20 → 1.0e+20, affiché \"1.0E+20\" ; \"9007199254740993\" → entier exact")
  void numberEncoding() {
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_NUMBER, "\"1e3\""), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_NUMBER)).isEqualTo("1000.0");
    long before = LotBCards.lastActivityId();
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_NUMBER, "1e20"), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_NUMBER)).isEqualTo("1.0e+20");
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, CARD).getFirst(),
        "field_set",
        "{\"field\":\"Estimation\",\"value\":\"1.0E+20\"}",
        Fixture.ALICE);
    assertStatus(
        t3.setRawValue(owner(), CARD, T3Fixture.FIELD_NUMBER, "\"9007199254740993\""), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_NUMBER)).isEqualTo("9007199254740993");
  }

  @Test
  @DisplayName(
      "SC-CARD-020 — select \"dup\" (deux options de même id) : field_set affiche le libellé de la"
          + " DERNIÈRE option (\"Second\") ; option non ASCII stockée en \\uXXXX")
  void selectDisplaysLastOptionLabel() {
    long before = LotBCards.lastActivityId();
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_SELECT, "\"dup\""), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_SELECT)).isEqualTo("\"dup\"");
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, CARD).getFirst(),
        "field_set",
        "{\"field\":\"Client\",\"value\":\"Second\"}",
        Fixture.ALICE);
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_SELECT, "\"opt_é\""), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_SELECT)).isEqualTo("\"opt_\\u00e9\"");
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_SELECT_NON_ASCII, "\"漢\""), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_SELECT_NON_ASCII)).isEqualTo("\"\\u6f22\"");
    assertError(
        t3.setRawValue(owner(), CARD, T3Fixture.FIELD_SELECT, "\"DUP\""), 400, "Option inconnue.");
  }

  @Test
  @DisplayName(
      "SC-CARD-020 — date : \"2026-12-01T23:30:00-05:00\" → \"2026-12-01\" (date écrite, sans"
          + " conversion), affichée 01/12/2026 ; \"2026-02-30\", \"tomorrow\", \"01/12/2026\" → 400"
          + " Date invalide. (H2) ; checkbox true → Oui")
  void dateAndCheckbox() {
    long before = LotBCards.lastActivityId();
    assertStatus(
        t3.setRawValue(owner(), CARD, T3Fixture.FIELD_DATE, "\"2026-12-01T23:30:00-05:00\""), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_DATE)).isEqualTo("\"2026-12-01\"");
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_CHECKBOX, "true"), 200);
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    LotBCards.assertEntry(
        entries.getFirst(),
        "field_set",
        "{\"field\":\"\\u00c9ch\\u00e9ance client\",\"value\":\"01\\/12\\/2026\"}",
        Fixture.ALICE);
    LotBCards.assertEntry(
        entries.get(1),
        "field_set",
        "{\"field\":\"Valid\\u00e9\",\"value\":\"Oui\"}",
        Fixture.ALICE);
    assertNoWrites(() -> {
      for (String raw : List.of("\"2026-02-30\"", "\"tomorrow\"", "\"01/12/2026\"", "\"12\"")) {
        assertError(
            t3.setRawValue(owner(), CARD, T3Fixture.FIELD_DATE, raw), 400, "Date invalide.");
      }
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-020 — url : javascript:alert(1) et data:… refusées (400 URL invalide.) ;"
          + " https://exemple.fr/a?b=1 acceptée, stockée avec \\/")
  void url() {
    assertNoWrites(() -> {
      for (String raw :
          List.of(
              "\"javascript:alert(1)\"",
              "\"JavaScript:alert(1)\"",
              "\"data:text/html,<script>alert(1)</script>\"",
              "\"exemple.fr\"",
              "\"https://exemple .fr\"")) {
        assertError(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_URL, raw), 400, "URL invalide.");
      }
    });
    assertStatus(
        t3.setRawValue(owner(), CARD, T3Fixture.FIELD_URL, "\"https://exemple.fr/a?b=1\""), 200);
    assertThat(storedValue(CARD, T3Fixture.FIELD_URL))
        .isEqualTo("\"https:\\/\\/exemple.fr\\/a?b=1\"");
  }

  @Test
  @DisplayName(
      "SC-CARD-020 — number \"1e400\" (Symfony : 500) → 400 Valeur numérique attendue. ; \"0x1A\","
          + " \"1_000\", true → 400 ; aucune écriture, jamais de 5xx")
  void numberRefusals() {
    assertNoWrites(() -> {
      for (String raw : List.of("\"1e400\"", "\"0x1A\"", "\"1_000\"", "true", "\"abc\"", "[1]")) {
        assertError(
            t3.setRawValue(owner(), CARD, T3Fixture.FIELD_NUMBER, raw),
            400,
            "Valeur numérique attendue.");
      }
    });
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"", "{}", "{\"value\":null}", "{\"value\":\"\"}"})
  @DisplayName(
      "SC-CARD-020 — corps vide, {}, value null ou \"\" → effacement : ligne supprimée, field_cleared"
          + " {\"field\":\"Estimation\",\"value\":null}, réponse = fiche sans la valeur")
  void clear(String body) {
    int card = T3Fixture.CARD_1;
    assertThat(valueRows(card, T3Fixture.FIELD_NUMBER)).isEqualTo(1);
    long before = LotBCards.lastActivityId();
    Response r = t3.setValue(owner(), card, T3Fixture.FIELD_NUMBER, body.isEmpty() ? null : body);
    assertStatus(r, 200);
    assertThat(customValue(r, T3Fixture.FIELD_NUMBER)).isNull();
    assertThat(valueRows(card, T3Fixture.FIELD_NUMBER)).isZero();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, card);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(),
        "field_cleared",
        "{\"field\":\"Estimation\",\"value\":null}",
        Fixture.ALICE);
  }

  @Test
  @DisplayName(
      "SC-CARD-020 — texte : 2 001 points de code → 2 000 (emoji entier), SANS trim ; affichage"
          + " field_set coupé à 80 de largeur avec « … »")
  void textTruncation() {
    String text = " " + "😀".repeat(1000) + "z".repeat(1000);
    long before = LotBCards.lastActivityId();
    assertStatus(
        t3.setValue(owner(), CARD, T3Fixture.FIELD_TEXT, "{\"value\":" + jsonString(text) + "}"),
        200);
    String expected = " " + "😀".repeat(1000) + "z".repeat(999);
    assertThat(customValue(t2.getCard(owner(), CARD), T3Fixture.FIELD_TEXT).asString())
        .isEqualTo(expected);
    String data = (String) LotBCards.activitiesSince(before, CARD).getFirst().get("data");
    assertThat(data)
        .startsWith("{\"field\":\"Commentaire\",\"value\":\" \\ud83d\\ude00")
        .endsWith("\\u2026\"}");
  }

  @Test
  @DisplayName(
      "SC-CARD-044 — valeurs héritées écrites par Symfony relues telles quelles (entier, flottants"
          + " 12.5, 1000.0, 1.0e+20, booléens, date, texte échappé, orpheline, non ASCII, URL)")
  void legacyValuesRead() {
    JsonNode v = json(t2.getCard(owner(), T3Fixture.CARD_LEGACY_VALUES)).get("customValues");
    assertThat(v.get(String.valueOf(T3Fixture.FIELD_NUMBER)).decimalValue())
        .isEqualByComparingTo("12");
    assertThat(v.get(String.valueOf(T3Fixture.FIELD_CHECKBOX)).asBoolean()).isTrue();
    assertThat(v.get(String.valueOf(T3Fixture.FIELD_DATE)).asString()).isEqualTo("2026-12-01");
    assertThat(v.get(String.valueOf(T3Fixture.FIELD_TEXT)).asString()).isEqualTo("Café 😀 a/b");
    assertThat(v.get(String.valueOf(T3Fixture.FIELD_SELECT)).asString()).isEqualTo("zz9");
    assertThat(v.get(String.valueOf(T3Fixture.FIELD_SELECT_NON_ASCII)).asString()).isEqualTo("rég");
    assertThat(v.get(String.valueOf(T3Fixture.FIELD_URL)).asString())
        .isEqualTo("https://exemple.fr/a");
    JsonNode one = json(t2.getCard(owner(), T3Fixture.CARD_1)).get("customValues");
    assertThat(one.get(String.valueOf(T3Fixture.FIELD_NUMBER)).decimalValue())
        .isEqualByComparingTo("12.5");
    assertThat(one.get(String.valueOf(T3Fixture.FIELD_CHECKBOX)).asBoolean()).isFalse();
    assertThat(
            json(t2.getCard(owner(), T3Fixture.CARD_2))
                .get("customValues")
                .get(String.valueOf(T3Fixture.FIELD_NUMBER))
                .decimalValue())
        .isEqualByComparingTo("1000");
    assertThat(
            json(t2.getCard(owner(), T3Fixture.CARD_3))
                .get("customValues")
                .get(String.valueOf(T3Fixture.FIELD_NUMBER))
                .decimalValue())
        .isEqualByComparingTo("1e20");
  }

  @Test
  @DisplayName(
      "SC-CARD-044 — filtres cf[…] sur les valeurs héritées et sur celles écrites par"
          + " board-service : orpheline, non ASCII, booléen, date")
  void filtersFindValues() {
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_SELECT_NON_ASCII, "\"rég\""), 200);
    Map<String, List<Integer>> expected = new LinkedHashMap<>();
    expected.put("cf[" + T3Fixture.FIELD_SELECT + "]=zz9", List.of(T3Fixture.CARD_LEGACY_VALUES));
    expected.put(
        "cf[" + T3Fixture.FIELD_SELECT_NON_ASCII + "]=rég",
        List.of(T3Fixture.CARD_LEGACY_VALUES, CARD));
    expected.put(
        "cf[" + T3Fixture.FIELD_CHECKBOX + "]=true", List.of(T3Fixture.CARD_LEGACY_VALUES));
    expected.put(
        "cf[" + T3Fixture.FIELD_DATE + "]=2026-12-01", List.of(T3Fixture.CARD_LEGACY_VALUES));
    expected.forEach((query, cards) -> {
      String[] kv = query.split("=", 2);
      Response r = t2.listCards(owner(), T3Fixture.LIST_OPEN, Map.of(kv[0], kv[1]));
      assertStatus(r, 200);
      assertThat(LotBCards.idsOf(json(r).get("items")))
          .as(query)
          .containsExactlyInAnyOrderElementsOf(cards);
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-020 — H1 : text et url exigent une chaîne (E22), checkbox un booléen JSON (E23),"
          + " select une chaîne (Option inconnue.) ; aucune écriture")
  void valueTypes() {
    assertNoWrites(() -> {
      assertError(
          t3.setRawValue(owner(), CARD, T3Fixture.FIELD_TEXT, "12"),
          400,
          "Le champ \"value\" doit être une chaîne de caractères.");
      assertError(
          t3.setRawValue(owner(), CARD, T3Fixture.FIELD_URL, "true"),
          400,
          "Le champ \"value\" doit être une chaîne de caractères.");
      assertError(
          t3.setRawValue(owner(), CARD, T3Fixture.FIELD_CHECKBOX, "1"),
          400,
          "Le champ \"value\" doit être un booléen.");
      assertError(
          t3.setRawValue(owner(), CARD, T3Fixture.FIELD_CHECKBOX, "\"false\""),
          400,
          "Le champ \"value\" doit être un booléen.");
      assertError(
          t3.setRawValue(owner(), CARD, T3Fixture.FIELD_SELECT, "12"), 400, "Option inconnue.");
      assertError(
          t3.setRawValue(owner(), CARD, T3Fixture.FIELD_DATE, "20261201"), 400, "Date invalide.");
    });
  }

  @Test
  @DisplayName("SC-CARD-020 — aucune outbox ni notification en T3")
  void noOutbox() {
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_F, "\"x\""), 200);
    assertThat(BoardDatabase.outboxCount()).isZero();
    assertThat(notificationBodies()).isEmpty();
  }
}
