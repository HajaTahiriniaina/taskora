package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.Fixture;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-047 (E26 corrigé) — aucune écriture ni entrée d'historique quand la valeur normalisée,
 * encodée selon R5, est identique au texte stocké (y compris un texte stocké par Symfony avec ses
 * échappements) ; effacer une valeur absente n'écrit rien. La réponse reste la fiche complète. Une
 * écriture effective donne exactement une entrée.
 */
class CustomValueHistoryIT extends T3ApiTestBase {
  private static final int CARD = T3Fixture.CARD_BLANK;

  private void assertUnchanged(int card, int field, String raw) {
    assertNoWrites(() -> {
      Response r = t3.setRawValue(owner(), card, field, raw);
      assertStatus(r, 200);
      assertThat(json(r).get("id").asInt()).as("fiche complète").isEqualTo(card);
      assertThat(json(r)).isEqualTo(json(t2.getCard(owner(), card)));
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-047 — \"12.50\" puis 12.5 (même valeur normalisée, mêmes octets 12.5) : une seule"
          + " entrée field_set, le second PUT n'écrit rien")
  void sameNumberTwice() {
    long before = LotBCards.lastActivityId();
    assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_NUMBER, "\"12.50\""), 200);
    assertUnchanged(CARD, T3Fixture.FIELD_NUMBER, "12.5");
    assertUnchanged(CARD, T3Fixture.FIELD_NUMBER, "\" 12.5 \"");
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(),
        "field_set",
        "{\"field\":\"Estimation\",\"value\":\"12.5\"}",
        Fixture.ALICE);
  }

  @Test
  @DisplayName(
      "SC-CARD-047 — valeurs héritées écrites par Symfony : même valeur renvoyée (12.5, \"1e3\""
          + " → 1000.0, false, option a1b2c3d4, texte échappé \\u00e9 \\ud83d\\ude00 \\/, URL"
          + " échappée, date) → aucune écriture")
  void sameAsLegacyStoredBytes() {
    assertUnchanged(T3Fixture.CARD_1, T3Fixture.FIELD_NUMBER, "\"12.5\"");
    assertUnchanged(T3Fixture.CARD_2, T3Fixture.FIELD_NUMBER, "\"1e3\"");
    assertUnchanged(T3Fixture.CARD_2, T3Fixture.FIELD_NUMBER, "1000.0");
    assertUnchanged(T3Fixture.CARD_3, T3Fixture.FIELD_NUMBER, "1e20");
    assertUnchanged(T3Fixture.CARD_1, T3Fixture.FIELD_CHECKBOX, "false");
    assertUnchanged(T3Fixture.CARD_1, T3Fixture.FIELD_SELECT, "\"a1b2c3d4\"");
    int legacy = T3Fixture.CARD_LEGACY_VALUES;
    assertUnchanged(legacy, T3Fixture.FIELD_NUMBER, "12");
    assertUnchanged(legacy, T3Fixture.FIELD_TEXT, jsonString("Café 😀 a/b"));
    assertUnchanged(legacy, T3Fixture.FIELD_URL, "\"https://exemple.fr/a\"");
    assertUnchanged(legacy, T3Fixture.FIELD_DATE, "\"2026-12-01T08:00:00Z\"");
    assertUnchanged(legacy, T3Fixture.FIELD_SELECT_NON_ASCII, "\"rég\"");
    assertUnchanged(legacy, T3Fixture.FIELD_CHECKBOX, "true");
  }

  @Test
  @DisplayName(
      "SC-CARD-047 — même valeur, octets différents : 1000 (entier) sur 1000.0 stocké → écriture"
          + " effective (1000) et une entrée field_set")
  void sameValueDifferentBytesIsAWrite() {
    int card = T3Fixture.CARD_2;
    long before = LotBCards.lastActivityId();
    assertStatus(t3.setRawValue(owner(), card, T3Fixture.FIELD_NUMBER, "1000"), 200);
    assertThat(storedValue(card, T3Fixture.FIELD_NUMBER)).isEqualTo("1000");
    assertThat(LotBCards.activitiesSince(before, card)).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-047 — effacer une valeur absente (null, \"\", {}, corps vide) → 200, aucune entrée"
          + " field_cleared, aucune écriture")
  void clearingAbsentValueWritesNothing() {
    assertNoWrites(() -> {
      for (String body : new String[] {"{\"value\":null}", "{\"value\":\"\"}", "{}", null}) {
        Response r = t3.setValue(owner(), CARD, T3Fixture.FIELD_TEXT, body);
        assertStatus(r, 200);
        assertThat(json(r).get("id").asInt()).isEqualTo(CARD);
      }
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-047 — effacer une valeur présente → une entrée field_cleared ; effacer à nouveau →"
          + " rien")
  void clearTwice() {
    int card = T3Fixture.CARD_1;
    long before = LotBCards.lastActivityId();
    assertStatus(t3.setRawValue(owner(), card, T3Fixture.FIELD_F, "null"), 200);
    assertNoWrites(
        () -> assertStatus(t3.setRawValue(owner(), card, T3Fixture.FIELD_F, "null"), 200));
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, card);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(), "field_cleared", "{\"field\":\"Notes\",\"value\":null}", Fixture.ALICE);
  }

  @Test
  @DisplayName(
      "SC-CARD-047 — changement réel de valeur : une entrée par écriture effective (a, b, a → 3"
          + " entrées)")
  void eachEffectiveWriteIsLogged() {
    long before = LotBCards.lastActivityId();
    for (String v : List.of("\"a\"", "\"b\"", "\"b\"", "\"a\"")) {
      assertStatus(t3.setRawValue(owner(), CARD, T3Fixture.FIELD_TEXT, v), 200);
    }
    assertThat(LotBCards.typesSince(before, CARD))
        .containsExactly("field_set", "field_set", "field_set");
  }
}
