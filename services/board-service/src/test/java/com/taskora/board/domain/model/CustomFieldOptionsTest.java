package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.board.domain.exception.ValidationException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-019 — nettoyage des options ({@code cleanOptions} de Symfony, règles E22 / H3 du
 * contrat), avec un générateur d'identifiants injecté : résultat déterministe.
 */
class CustomFieldOptionsTest {

  private static Map<String, @Nullable Object> option(@Nullable Object... pairs) {
    Map<String, @Nullable Object> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      m.put(String.valueOf(pairs[i]), pairs[i + 1]);
    }
    return m;
  }

  private static Supplier<String> ids(String... values) {
    Iterator<String> it = Arrays.asList(values).iterator();
    return it::next;
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — libellé vide ignoré, trim de PHP, 60 points de code, id généré injecté,"
          + " couleur par défaut, clés en trop perdues, ordre conservé")
  void cleaning() {
    List<Object> raw = new ArrayList<>();
    raw.add(option("label", "  Premier \t"));
    raw.add(option("id", "x", "label", ""));
    raw.add(option("id", "y", "label", " \n\r\0\u000B "));
    raw.add(option("id", "z", "label", "Z", "color", "#ef4444", "extra", 1));
    raw.add(option("id", null, "label", "Nul", "color", null));
    CustomFieldOptions o = CustomFieldOptions.clean(raw, ids("0a1b2c3d", "deadbeef"));
    assertThat(o.options())
        .containsExactly(
            new CustomFieldOptions.Option("0a1b2c3d", "Premier", "#94a3b8"),
            new CustomFieldOptions.Option("z", "Z", "#ef4444"),
            new CustomFieldOptions.Option("deadbeef", "Nul", "#94a3b8"));
    assertThat(o.toJson())
        .isEqualTo(
            "[{\"id\":\"0a1b2c3d\",\"label\":\"Premier\",\"color\":\"#94a3b8\"},"
                + "{\"id\":\"z\",\"label\":\"Z\",\"color\":\"#ef4444\"},"
                + "{\"id\":\"deadbeef\",\"label\":\"Nul\",\"color\":\"#94a3b8\"}]");
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — le générateur n'est appelé que pour les options sans id (ni pour un id vide,"
          + " ni pour une option ignorée) ; deux appels identiques donnent le même JSON")
  void generatorOnlyForMissingIds() {
    List<Object> raw =
        List.of(
            option("id", "", "label", "Vide"),
            option("label", "   "),
            option("label", "A"),
            option("id", "dup", "label", "B"),
            option("id", "dup", "label", "C"));
    AtomicInteger calls = new AtomicInteger();
    Supplier<String> gen =
        () -> {
          calls.incrementAndGet();
          return "cafe0001";
        };
    String first = CustomFieldOptions.clean(raw, gen).toJson();
    assertThat(calls).hasValue(1);
    assertThat(CustomFieldOptions.clean(raw, gen).toJson()).isEqualTo(first);
    assertThat(first)
        .isEqualTo(
            "[{\"id\":\"\",\"label\":\"Vide\",\"color\":\"#94a3b8\"},"
                + "{\"id\":\"cafe0001\",\"label\":\"A\",\"color\":\"#94a3b8\"},"
                + "{\"id\":\"dup\",\"label\":\"B\",\"color\":\"#94a3b8\"},"
                + "{\"id\":\"dup\",\"label\":\"C\",\"color\":\"#94a3b8\"}]");
  }

  @Test
  @DisplayName(
      "SC-CARD-019 — 60 points de code : un emoji compte 1 et n'est jamais coupé ; espace"
          + " insécable non retiré (trim de PHP) ; non ASCII encodé \\uXXXX (R5)")
  void codePointsAndEncoding() {
    String label = "😀".repeat(61);
    CustomFieldOptions o =
        CustomFieldOptions.clean(
            List.of(option("id", "e", "label", label), option("id", "n", "label", " é ")), ids());
    assertThat(o.options().getFirst().label()).isEqualTo("😀".repeat(60));
    assertThat(o.options().get(1).label()).isEqualTo(" é ");
    assertThat(o.toJson())
        .endsWith("{\"id\":\"n\",\"label\":\"\\u00a0\\u00e9\\u00a0\",\"color\":\"#94a3b8\"}]");
  }

  @Test
  @DisplayName("SC-CARD-019 — null ou liste vide : aucune option, stockée []")
  void empty() {
    assertThat(CustomFieldOptions.clean(null, ids()).options()).isEmpty();
    assertThat(CustomFieldOptions.clean(null, ids()).toJson()).isEqualTo("[]");
    assertThat(CustomFieldOptions.clean(List.of(), ids()).toJson()).isEqualTo("[]");
  }

  @Test
  @DisplayName(
      "SC-CARD-050 (E22 / H3) — non-tableau, élément non objet, id/label/color non chaîne : 400"
          + " messages exacts, dans l'ordre (élément par élément : objet, id, label, color)")
  void typeErrors() {
    assertError("x", "Le champ \"options\" doit être un tableau.");
    assertError(Map.of("a", option("label", "A")), "Le champ \"options\" doit être un tableau.");
    assertError(List.of(1), "Chaque option doit être un objet.");
    assertError(
        List.of(option("id", 12, "label", 12, "color", 12)),
        "Le champ \"options.id\" doit être une chaîne de caractères.");
    assertError(
        List.of(option("label", true, "color", 12)),
        "Le champ \"options.label\" doit être une chaîne de caractères.");
    assertError(
        List.of(option("label", "A", "color", 12)),
        "Le champ \"options.color\" doit être une chaîne de caractères.");
    // Le premier élément fautif l'emporte, même si un suivant est faux autrement.
    assertError(
        List.of(option("label", "A", "color", 12), "x"),
        "Le champ \"options.color\" doit être une chaîne de caractères.");
    assertError(List.of("x", option("id", 12)), "Chaque option doit être un objet.");
  }

  private static void assertError(Object raw, String message) {
    assertThatThrownBy(() -> CustomFieldOptions.clean(raw, ids("0a1b2c3d")))
        .isInstanceOf(ValidationException.class)
        .hasMessage(message);
  }
}
