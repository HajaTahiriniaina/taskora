package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.adapter.out.json.JacksonRequestBodyParser;
import com.taskora.board.compat.T3MirrorCompatibilityTest;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.support.T3Oracle;
import com.taskora.board.support.T3Oracle.ValueCase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-044, SC-CARD-020 — normalisation des valeurs de champs, paramétrée par l'oracle PHP
 * ({@code php-oracle/t3-values.json}, généré depuis le vrai code de Symfony et le type {@code json}
 * de Doctrine). Pour chaque entrée du corpus : même statut, mêmes octets stockés, même valeur
 * affichée, même {@code activity.data} ; ou écart associé ICI, explicitement, à une clé de {@link
 * T3MirrorCompatibilityTest#T3_INTENTIONAL_DIVERGENCES} (§1.6 de l'ordre de travail T3). Un écart
 * sans clé échoue ; une entrée associée qui ne diffère plus échoue aussi.
 *
 * <p>La valeur passe par le vrai analyseur de corps ({@link JacksonRequestBodyParser}) : les
 * nombres JSON arrivent en {@code Integer}, {@code BigInteger} ou {@code Double}, comme en
 * production.
 */
public class CustomValueNormalizationTest {

  /**
   * Entrées du corpus dont le résultat diffère de Symfony, par décision (clé → §1.6). Classement :
   * nombre infini (500 de Symfony → 400) ; date illisible (500 → 400) ; date hors de la grammaire
   * du contrat (H2 : {@code AAAA-MM-JJ} ou {@code AAAA-MM-JJTHH:MM[:SS[.f{1,9}]](Z|±HH:MM)}, date
   * de calendrier valide, heures 00–23, minutes et secondes 00–59, décalage ±00:00 à ±23:59) ; type
   * JSON de {@code value} (H1).
   */
  public static final Map<String, String> DIVERGENT_ENTRIES =
      Map.ofEntries(
          // §1.4 point 7 : « 1e400 » (infini) → 400 Valeur numérique attendue. (Symfony : 500)
          Map.entry("num-065", "PHP500-T3-nombre-infini"),
          Map.entry("num-066", "PHP500-T3-nombre-infini"),
          Map.entry("num-067", "PHP500-T3-nombre-infini"),
          Map.entry("num-068", "PHP500-T3-nombre-infini"),
          // H1 : checkbox exige un booléen JSON
          Map.entry("chk-003", "H1-T3-value-types"),
          Map.entry("chk-004", "H1-T3-value-types"),
          Map.entry("chk-005", "H1-T3-value-types"),
          Map.entry("chk-006", "H1-T3-value-types"),
          Map.entry("chk-007", "H1-T3-value-types"),
          Map.entry("chk-008", "H1-T3-value-types"),
          Map.entry("chk-009", "H1-T3-value-types"),
          Map.entry("chk-010", "H1-T3-value-types"),
          Map.entry("chk-013", "H1-T3-value-types"),
          Map.entry("chk-014", "H1-T3-value-types"),
          Map.entry("chk-015", "H1-T3-value-types"),
          Map.entry("chk-016", "H1-T3-value-types"),
          Map.entry("chk-017", "H1-T3-value-types"),
          // H2 : formats acceptés par PHP hors de la grammaire du contrat
          Map.entry("date-009", "H2-T3-dates-hors-iso"),
          Map.entry("date-010", "H2-T3-dates-hors-iso"),
          Map.entry("date-011", "H2-T3-dates-hors-iso"),
          Map.entry("date-012", "H2-T3-dates-hors-iso"),
          Map.entry("date-013", "H2-T3-dates-hors-iso"),
          Map.entry("date-017", "H2-T3-dates-hors-iso"),
          Map.entry("date-022", "H2-T3-dates-hors-iso"),
          Map.entry("date-023", "H2-T3-dates-hors-iso"),
          Map.entry("date-024", "H2-T3-dates-hors-iso"),
          Map.entry("date-027", "H2-T3-dates-hors-iso"),
          Map.entry("date-028", "H2-T3-dates-hors-iso"),
          Map.entry("date-029", "H2-T3-dates-hors-iso"),
          Map.entry("date-030", "H2-T3-dates-hors-iso"),
          Map.entry("date-032", "H2-T3-dates-hors-iso"),
          Map.entry("date-033", "H2-T3-dates-hors-iso"),
          Map.entry("date-037", "H2-T3-dates-hors-iso"),
          Map.entry("date-039", "H2-T3-dates-hors-iso"),
          Map.entry("date-040", "H2-T3-dates-hors-iso"),
          Map.entry("date-042", "H2-T3-dates-hors-iso"),
          Map.entry("date-043", "H2-T3-dates-hors-iso"),
          Map.entry("date-044", "H2-T3-dates-hors-iso"),
          Map.entry("date-046", "H2-T3-dates-hors-iso"),
          Map.entry("date-047", "H2-T3-dates-hors-iso"),
          // H2 : formats relatifs (entrées « volatile » de l'oracle, statut seul)
          Map.entry("date-048", "H2-T3-dates-hors-iso"),
          Map.entry("date-049", "H2-T3-dates-hors-iso"),
          Map.entry("date-050", "H2-T3-dates-hors-iso"),
          Map.entry("date-051", "H2-T3-dates-hors-iso"),
          Map.entry("date-052", "H2-T3-dates-hors-iso"),
          // §1.4 point 7 : date illisible → 400 Date invalide. (Symfony : 500)
          Map.entry("date-015", "PHP500-T3-date-illisible"),
          Map.entry("date-016", "PHP500-T3-date-illisible"),
          Map.entry("date-018", "PHP500-T3-date-illisible"),
          Map.entry("date-019", "PHP500-T3-date-illisible"),
          Map.entry("date-031", "PHP500-T3-date-illisible"),
          Map.entry("date-041", "PHP500-T3-date-illisible"),
          // H1 : date exige une chaîne
          Map.entry("date-020", "H1-T3-value-types"),
          Map.entry("date-021", "H1-T3-value-types"),
          Map.entry("date-036", "H1-T3-value-types"),
          // H1 : url et text exigent une chaîne
          Map.entry("url-092", "H1-T3-value-types"),
          Map.entry("url-093", "H1-T3-value-types"),
          Map.entry("url-094", "H1-T3-value-types"),
          Map.entry("txt-031", "H1-T3-value-types"),
          Map.entry("txt-032", "H1-T3-value-types"),
          Map.entry("txt-033", "H1-T3-value-types"),
          Map.entry("txt-034", "H1-T3-value-types"),
          Map.entry("txt-035", "H1-T3-value-types"),
          Map.entry("txt-036", "H1-T3-value-types"),
          Map.entry("txt-037", "H1-T3-value-types"),
          Map.entry("txt-038", "H1-T3-value-types"),
          Map.entry("txt-041", "H1-T3-value-types"));

  private static final JacksonRequestBodyParser PARSER = new JacksonRequestBodyParser();

  static Stream<Arguments> cases() {
    return T3Oracle.valueCases().stream().map(c -> Arguments.of(c.id(), c));
  }

  private static @Nullable Object valueOf(ValueCase c) {
    return PARSER.parse(c.body().getBytes(StandardCharsets.UTF_8)).raw("value");
  }

  private static CustomFieldType type(ValueCase c) {
    return CustomFieldType.valueOf(c.type().toUpperCase(Locale.ROOT));
  }

  /** Résultat de board-service au format de l'oracle : {@code set|stocké|affiché}, etc. */
  private static String outcome(ValueCase c) {
    try {
      CustomValueNormalizer.Result r =
          CustomValueNormalizer.normalize(type(c), T3Oracle.selectOptions(), valueOf(c));
      return switch (r) {
        case CustomValueNormalizer.Clear clear -> "clear";
        case CustomValueNormalizer.Set set ->
            c.volatileEntry() ? "set" : "set|" + set.storedJson() + "|" + set.display();
      };
    } catch (ValidationException e) {
      return "400:" + e.getMessage();
    }
  }

  private static String phpOutcome(ValueCase c) {
    if ("set".equals(c.status()) && !c.volatileEntry()) {
      return "set|" + c.stored() + "|" + c.display();
    }
    return c.status();
  }

  /** Réponse de board-service attendue pour une divergence, d'après sa clé et le type. */
  private static String divergentOutcome(String key, String type) {
    return "400:"
        + switch (key) {
          case "PHP500-T3-nombre-infini" -> "Valeur numérique attendue.";
          case "PHP500-T3-date-illisible", "H2-T3-dates-hors-iso" -> DomainMessages.INVALID_DATE;
          case "H1-T3-value-types" ->
              switch (type) {
                case "text", "url" -> DomainMessages.notString("value");
                case "checkbox" -> "Le champ \"value\" doit être un booléen.";
                case "date" -> DomainMessages.INVALID_DATE;
                default -> throw new AssertionError("H1 inattendu pour le type " + type);
              };
          default -> throw new AssertionError("clé sans réponse attendue : " + key);
        };
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName(
      "SC-CARD-044 — entrée de l'oracle PHP : même statut, mêmes octets stockés, même valeur"
          + " affichée, ou divergence explicitement listée (§1.6) ; jamais de 5xx")
  void sameAsPhpOrListedDivergence(String id, ValueCase c) {
    String actual = outcome(c);
    String php = phpOutcome(c);
    String key = DIVERGENT_ENTRIES.get(id);
    if (key == null) {
      assertThat(actual)
          .as(
              "%s (%s, corps %s) : écart avec Symfony sans clé de divergence",
              id, c.type(), c.body())
          .isEqualTo(php);
    } else {
      assertThat(T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES)
          .as("clé %s de %s", key, id)
          .containsKey(key);
      assertThat(actual)
          .as("%s : listée en divergence %s mais identique à Symfony", id, key)
          .isNotEqualTo(php);
      assertThat(actual)
          .as("%s (%s, corps %s) : réponse attendue pour %s", id, c.type(), c.body(), key)
          .isEqualTo(divergentOutcome(key, c.type()));
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName(
      "SC-ACTIVITY-008 (T3) — activity.data de field_set / field_cleared identique octet pour"
          + " octet à Symfony (valeur affichée encodée par PhpJsonEncoder)")
  void activityDataSameAsPhp(String id, ValueCase c) {
    if (DIVERGENT_ENTRIES.containsKey(id) || c.activityData() == null) {
      return;
    }
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put("field", T3Oracle.fieldName());
    CustomValueNormalizer.Result r =
        CustomValueNormalizer.normalize(type(c), T3Oracle.selectOptions(), valueOf(c));
    data.put("value", r instanceof CustomValueNormalizer.Set set ? set.display() : null);
    assertThat(PhpJsonEncoder.encode(data)).as(id).isEqualTo(c.activityData());
  }

  @Test
  @DisplayName(
      "SC-CARD-044 — exemples du scénario : 12, \"12.50\", \"1e3\", option, true, date-heure,"
          + " texte avec /, accents et emoji")
  void scenarioExamples() {
    List<CustomFieldOptions.Option> opts =
        List.of(new CustomFieldOptions.Option("a1b2c3d4", "Société", "#94a3b8"));
    assertThat(stored(CustomFieldType.NUMBER, opts, 12)).isEqualTo("12");
    assertThat(stored(CustomFieldType.NUMBER, opts, "12.50")).isEqualTo("12.5");
    assertThat(stored(CustomFieldType.NUMBER, opts, "1e3")).isEqualTo("1000.0");
    assertThat(stored(CustomFieldType.SELECT, opts, "a1b2c3d4")).isEqualTo("\"a1b2c3d4\"");
    assertThat(stored(CustomFieldType.CHECKBOX, opts, true)).isEqualTo("true");
    assertThat(stored(CustomFieldType.DATE, opts, "2026-12-01T10:00:00Z"))
        .isEqualTo("\"2026-12-01\"");
    assertThat(stored(CustomFieldType.TEXT, opts, "a/b é 😀"))
        .isEqualTo("\"a\\/b \\u00e9 \\ud83d\\ude00\"");
  }

  private static String stored(
      CustomFieldType type, List<CustomFieldOptions.Option> opts, Object value) {
    CustomValueNormalizer.Result r = CustomValueNormalizer.normalize(type, opts, value);
    assertThat(r).isInstanceOf(CustomValueNormalizer.Set.class);
    return ((CustomValueNormalizer.Set) r).storedJson();
  }

  @Test
  @DisplayName(
      "SC-CARD-020 — effacement : value absente, null ou \"\" pour chaque type ; select : valeur"
          + " affichée = libellé de la DERNIÈRE option portant l'id")
  void clearAndLastOptionLabel() {
    for (CustomFieldType t : CustomFieldType.values()) {
      assertThat(CustomValueNormalizer.normalize(t, List.of(), null))
          .as("%s null", t)
          .isInstanceOf(CustomValueNormalizer.Clear.class);
      assertThat(CustomValueNormalizer.normalize(t, List.of(), ""))
          .as("%s \"\"", t)
          .isInstanceOf(CustomValueNormalizer.Clear.class);
    }
    List<CustomFieldOptions.Option> dup =
        List.of(
            new CustomFieldOptions.Option("dup", "Premier", "#94a3b8"),
            new CustomFieldOptions.Option("dup", "Second", "#94a3b8"));
    assertThat(CustomValueNormalizer.normalize(CustomFieldType.SELECT, dup, "dup"))
        .isEqualTo(new CustomValueNormalizer.Set("\"dup\"", "Second"));
  }

  // ------------------------------------------------------------------ gardes de l'oracle

  @Test
  @DisplayName(
      "SC-CARD-044 — oracle à jour : sources Symfony de l'image identiques à backend/src, corpus"
          + " et script inchangés depuis la génération, PHP 8.4, doctrine/dbal 4.6, précisions -1 et"
          + " 14, fuseau de Paris")
  void oracleIsCurrent() {
    JsonNode header = T3Oracle.values().get("header");
    assertThat(header.get("php").asString()).startsWith("8.4.");
    assertThat(header.get("doctrineDbal").asString()).startsWith("4.6.");
    assertThat(header.get("serializePrecision").asString()).isEqualTo("-1");
    assertThat(header.get("precision").asString()).isEqualTo("14");
    assertThat(header.get("timezone").asString()).isEqualTo("Europe/Paris");
    assertThat(header.get("image").asString()).startsWith("sha256:");
    for (JsonNode h : List.of(header, T3Oracle.options().get("header"))) {
      assertThat(h.get("corpusSha256").asString())
          .as("t3-corpus.json modifié sans régénérer l'oracle (generate.sh)")
          .isEqualTo(T3Oracle.sha256(T3Oracle.DIR.resolve("t3-corpus.json")));
      assertThat(h.get("oracleSha256").asString())
          .as("t3-oracle.php modifié sans régénérer l'oracle")
          .isEqualTo(T3Oracle.sha256(T3Oracle.DIR.resolve("t3-oracle.php")));
      h.get("sources")
          .properties()
          .forEach(e ->
              assertThat(e.getValue().asString())
                  .as("%s : backend modifié depuis la génération de l'oracle", e.getKey())
                  .isEqualTo(
                      T3Oracle.sha256(
                          Path.of("src/test/resources/php-source").resolve(e.getKey()))));
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-044 — corpus : chaque type couvert, au moins 60 URL, ids stables et uniques, toutes"
          + " les entrées présentes dans l'oracle dans l'ordre")
  void corpusCoverage() {
    List<String> corpusIds = new ArrayList<>();
    T3Oracle.corpus().get("values").forEach(n -> corpusIds.add(n.get("id").asString()));
    List<ValueCase> cases = T3Oracle.valueCases();
    assertThat(cases.stream().map(ValueCase::id).toList()).isEqualTo(corpusIds);
    assertThat(new HashSet<>(corpusIds)).hasSameSizeAs(corpusIds);
    Map<String, Long> byType = new TreeMap<>();
    cases.forEach(c -> byType.merge(c.type(), 1L, Long::sum));
    assertThat(byType.keySet())
        .containsExactlyInAnyOrder("text", "number", "date", "checkbox", "select", "url");
    assertThat(byType.get("url")).isGreaterThanOrEqualTo(60);
    assertThat(cases).allMatch(c -> c.id().matches("(num|chk|date|sel|url|txt)-\\d{3}"));
  }

  @Test
  @DisplayName(
      "§1.6 — les divergences de l'oracle désignent des entrées du corpus et des clés de"
          + " T3_INTENTIONAL_DIVERGENCES (H1, H2, 500 de Symfony) ; aucune autre exclusion")
  void divergenceMapIsConsistent() {
    Set<String> ids = new HashSet<>();
    T3Oracle.valueCases().forEach(c -> ids.add(c.id()));
    assertThat(ids).containsAll(DIVERGENT_ENTRIES.keySet());
    assertThat(Set.copyOf(DIVERGENT_ENTRIES.values()))
        .containsExactlyInAnyOrder(
            "PHP500-T3-nombre-infini",
            "PHP500-T3-date-illisible",
            "H2-T3-dates-hors-iso",
            "H1-T3-value-types");
    assertThat(T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES.keySet())
        .containsAll(DIVERGENT_ENTRIES.values());
    // Toute 500 de Symfony est associée à une divergence (jamais de 5xx dans board-service).
    T3Oracle.valueCases().stream()
        .filter(c -> c.status().startsWith("500:"))
        .forEach(c ->
            assertThat(DIVERGENT_ENTRIES).as("500 de Symfony sur %s", c.id()).containsKey(c.id()));
  }
}
