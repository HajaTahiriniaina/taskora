package com.taskora.notification.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture de l'oracle PHP de T0 ({@code src/test/resources/php-oracle/t0-*.json}), produit par le
 * VRAI code de Symfony dans un conteneur jetable de l'image {@code api} (generate.sh,
 * notification-migration.md §4). La CI ne relance jamais PHP. Les chaînes non UTF-8 sont codées
 * {@code {"b64": …}}.
 */
public final class PhpOracle {
  public static final JsonMapper JSON = JsonMapper.builder().build();

  private PhpOracle() {}

  public static JsonNode document(String file) {
    try (InputStream in = PhpOracle.class.getResourceAsStream("/php-oracle/" + file)) {
      Objects.requireNonNull(in, "oracle absent du classpath : " + file);
      return JSON.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Résultats d'une sortie de l'oracle, contrôlés (en-tête complet, sources gardées). */
  public static List<JsonNode> results(String file) {
    JsonNode doc = document(file);
    JsonNode header = doc.get("header");
    assertThat(header.get("generator").asString())
        .as("oracle produit par generate.sh (jamais écrit à la main)")
        .isEqualTo("services/notification-service/src/test/resources/php-oracle/generate.sh");
    assertThat(header.get("image").asString()).startsWith("sha256:");
    assertThat(header.get("php").asString()).isNotBlank();
    assertThat(header.get("timezone").asString()).isEqualTo("Europe/Paris");
    assertThat(header.get("sources").size()).as("13 sources gardées").isEqualTo(13);
    List<JsonNode> out = new ArrayList<>();
    for (JsonNode r : doc.get("results")) {
      out.add(r);
    }
    assertThat(out).as("résultats de %s", file).isNotEmpty();
    return out;
  }

  public static boolean isBinary(JsonNode node) {
    return node != null && node.isObject() && node.size() == 1 && node.has("b64");
  }

  /** Octets d'une entrée ou d'une sortie (chaîne UTF-8 ou {@code {"b64": …}}). */
  public static byte[] bytes(JsonNode node) {
    return isBinary(node)
        ? Base64.getDecoder().decode(node.get("b64").asString())
        : node.asString().getBytes(StandardCharsets.UTF_8);
  }

  /** Chaîne UTF-8 (échoue sur une chaîne binaire). */
  public static String str(JsonNode node) {
    assertThat(isBinary(node)).as("chaîne binaire non représentable : %s", node).isFalse();
    return node.asString();
  }

  public static boolean threw(JsonNode result) {
    return result.has("exception");
  }

  /** Valeur JSON convertie en Java ({@code Map}, {@code List}, chaîne, nombre, booléen, nul). */
  public static Object java(JsonNode node) {
    if (node == null || node.isMissingNode() || node.isNull()) {
      return null;
    }
    return JSON.convertValue(node, Object.class);
  }

  /** Entier ou nul. */
  public static Integer integer(JsonNode node) {
    return node == null || node.isNull() ? null : node.asInt();
  }

  /** Chaîne ou nul. */
  public static String text(JsonNode node) {
    return node == null || node.isNull() ? null : str(node);
  }
}
