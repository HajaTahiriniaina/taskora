package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.adapter.out.json.JacksonRequestBodyParser;
import com.taskora.board.compat.T3MirrorCompatibilityTest;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.support.T3Oracle;
import com.taskora.board.support.T3Oracle.OptionCase;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-CARD-019, SC-CARD-044 — nettoyage des options paramétré par l'oracle PHP ({@code
 * php-oracle/t3-options.json} : {@code cleanOptions} de Symfony et type {@code json} de Doctrine).
 * L'identifiant généré est injecté ({@code <generated>}, comme dans l'oracle) : sortie
 * déterministe. Chaque entrée donne les mêmes octets que Symfony, ou est associée ici à la
 * divergence {@code E22-T3-options} (H3 : options non tableau, élément non objet, {@code id}/{@code
 * label}/{@code color} non chaîne) avec le message exact du contrat.
 */
class CustomFieldOptionsOracleTest {
  private static final String NOT_ARRAY = "Le champ \"options\" doit être un tableau.";
  private static final String NOT_OBJECT = "Chaque option doit être un objet.";
  private static final String ID = "Le champ \"options.id\" doit être une chaîne de caractères.";
  private static final String LABEL =
      "Le champ \"options.label\" doit être une chaîne de caractères.";
  private static final String COLOR =
      "Le champ \"options.color\" doit être une chaîne de caractères.";

  /** Entrées divergentes (toutes sous la clé {@code E22-T3-options}) → message attendu. */
  static final Map<String, String> DIVERGENT_ENTRIES =
      Map.ofEntries(
          Map.entry("opt-013", NOT_ARRAY), // {"a":{…}} : objet JSON
          Map.entry("opt-014", NOT_ARRAY), // "x"
          Map.entry("opt-015", NOT_ARRAY), // 12
          Map.entry("opt-016", NOT_ARRAY), // true
          Map.entry("opt-031", NOT_ARRAY), // {}
          Map.entry("opt-037", NOT_ARRAY), // ""
          Map.entry("opt-038", NOT_ARRAY), // false
          Map.entry("opt-039", NOT_ARRAY), // 1.5
          Map.entry("opt-017", NOT_OBJECT), // [1]
          Map.entry("opt-018", NOT_OBJECT), // ["x"]
          Map.entry("opt-019", NOT_OBJECT), // [null]
          Map.entry("opt-020", NOT_OBJECT), // [[]]
          Map.entry("opt-021", ID), // id 12
          Map.entry("opt-024", ID), // id true
          Map.entry("opt-028", ID), // id ["x"]
          Map.entry("opt-022", LABEL), // label 12
          Map.entry("opt-025", LABEL), // label true
          Map.entry("opt-026", LABEL), // label false
          Map.entry("opt-027", LABEL), // label ["x"]
          Map.entry("opt-023", COLOR)); // color 12

  private static final String KEY = "E22-T3-options";
  private static final JacksonRequestBodyParser PARSER = new JacksonRequestBodyParser();

  static Stream<Arguments> cases() {
    return T3Oracle.optionCases().stream().map(c -> Arguments.of(c.id(), c));
  }

  private static String outcome(OptionCase c) {
    Object raw = PARSER.parse(c.body().getBytes(StandardCharsets.UTF_8)).raw("options");
    try {
      return "set|" + CustomFieldOptions.clean(raw, () -> T3Oracle.GENERATED).toJson();
    } catch (ValidationException e) {
      return "400:" + e.getMessage();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName(
      "SC-CARD-019 — options de l'oracle PHP : mêmes octets que cleanOptions + Doctrine, ou"
          + " divergence E22-T3-options avec le message exact")
  void sameAsPhpOrListedDivergence(String id, OptionCase c) {
    String actual = outcome(c);
    String php = "set".equals(c.status()) ? "set|" + c.stored() : c.status();
    String message = DIVERGENT_ENTRIES.get(id);
    if (message == null) {
      assertThat(actual)
          .as("%s (corps %s) : écart sans clé de divergence", id, c.body())
          .isEqualTo(php);
    } else {
      assertThat(actual).as("%s : listée mais identique à Symfony", id).isNotEqualTo(php);
      assertThat(actual).as("%s (corps %s)", id, c.body()).isEqualTo("400:" + message);
    }
  }

  @Test
  @DisplayName(
      "§1.6 — E22-T3-options est une clé décidée ; les entrées divergentes existent ; Symfony"
          + " n'a jamais répondu 5xx sur ce corpus")
  void divergenceMapIsConsistent() {
    assertThat(T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES).containsKey(KEY);
    Set<String> ids = new HashSet<>();
    T3Oracle.optionCases().forEach(c -> ids.add(c.id()));
    assertThat(ids).containsAll(DIVERGENT_ENTRIES.keySet());
    assertThat(T3Oracle.optionCases()).allMatch(c -> "set".equals(c.status()));
  }
}
