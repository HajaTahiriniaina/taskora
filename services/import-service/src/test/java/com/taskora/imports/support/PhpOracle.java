package com.taskora.imports.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture de l'oracle PHP de T0 ({@code src/test/resources/php-oracle/t0-*.json}), produit par le
 * VRAI code de Symfony dans un conteneur jetable de l'image {@code api} (generate.sh, I-ADR-8). La
 * CI ne relance jamais PHP.
 */
public final class PhpOracle {
  public static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  private PhpOracle() {}

  private static JsonNode read(String path) {
    try (InputStream in = PhpOracle.class.getResourceAsStream("/php-oracle/" + path)) {
      Objects.requireNonNull(in, "absent du classpath : " + path);
      return JSON.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Entrées (t0-cases.json). */
  public static JsonNode cases() {
    return read("t0-cases.json");
  }

  /** Résultats d'une sortie de l'oracle, contrôlés (en-tête complet, sources gardées). */
  public static List<JsonNode> results(String file) {
    JsonNode doc = read(file);
    JsonNode header = doc.get("header");
    assertThat(header.get("generator").asString())
        .as("oracle produit par generate.sh (jamais écrit à la main)")
        .isEqualTo("services/import-service/src/test/resources/php-oracle/generate.sh");
    assertThat(header.get("image").asString()).startsWith("sha256:");
    assertThat(header.get("php").asString()).isNotBlank();
    assertThat(header.get("timezone").asString()).isEqualTo("Europe/Paris");
    assertThat(header.get("sources").size()).as("6 sources gardées").isEqualTo(6);
    List<JsonNode> out = new ArrayList<>();
    for (JsonNode r : doc.get("results")) {
      out.add(r);
    }
    assertThat(out).as("résultats de %s", file).isNotEmpty();
    return out;
  }

  /** Export de {@code php-oracle/exports/<nom>.json} sous la forme neutre d'I-ADR-1 point 5. */
  public static Object export(String name) {
    return JSON.convertValue(read("exports/" + name + ".json"), Object.class);
  }

  public static boolean threw(JsonNode result) {
    return result.has("exception");
  }

  /**
   * Valeur JSON en Java canonique : entiers en {@code Long}, objets et tableaux vides, tableaux et
   * objets parcourus ; un tableau vide reste une liste (PHP encode {@code {}} en {@code []}).
   */
  public static Object java(JsonNode node) {
    if (node == null || node.isMissingNode() || node.isNull()) {
      return null;
    }
    return canonical(JSON.convertValue(node, Object.class));
  }

  /** Comme {@link #java} ; un tableau vide devient un objet vide (charges d'historique). */
  public static Object javaEmptyAsMap(JsonNode node) {
    Object v = java(node);
    return v instanceof List<?> l && l.isEmpty() ? Map.of() : v;
  }

  /** Entiers en {@code Long}, nombres décimaux en {@code BigDecimal} sans zéros inutiles. */
  public static Object canonical(Object v) {
    if (v instanceof Map<?, ?> m) {
      Map<String, Object> out = new LinkedHashMap<>();
      m.forEach((k, x) -> out.put(String.valueOf(k), canonical(x)));
      return out;
    }
    if (v instanceof List<?> l) {
      List<Object> out = new ArrayList<>();
      l.forEach(x -> out.add(canonical(x)));
      return out;
    }
    if (v instanceof Integer || v instanceof Long || v instanceof Short) {
      return ((Number) v).longValue();
    }
    if (v instanceof BigInteger b) {
      return b.longValueExact();
    }
    if (v instanceof BigDecimal d) {
      return d.stripTrailingZeros().scale() <= 0
          ? (Object) d.longValueExact()
          : d.stripTrailingZeros();
    }
    if (v instanceof Double d) {
      return canonical(BigDecimal.valueOf(d));
    }
    return v;
  }
}
