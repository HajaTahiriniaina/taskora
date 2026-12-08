package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lecture de l'oracle PHP de T0 ({@code src/test/resources/php-oracle/t0-*.json}), produit par le
 * VRAI code de Symfony dans un conteneur jetable de l'image {@code api} (generate.sh,
 * attachment-migration.md §12). La CI ne relance jamais PHP : les tests lisent ces fichiers
 * versionnés. Les chaînes non UTF-8 sont codées {@code {"b64": …}} : elles ne sont pas
 * représentables dans une {@code String} Java et sont signalées par {@link #isBinary(JsonNode)}.
 */
public final class PhpOracle {
  public static final JsonMapper JSON = JsonMapper.builder().build();

  /** Partie aléatoire des clés du jeu d'entrées ({@code t0-cases.json}, champ {@code hex}). */
  public static final String HEX = "0123456789abcdef0123456789abcdef";

  private PhpOracle() {}

  /** Document complet d'une sortie de l'oracle ({@code header} et {@code results}). */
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
        .isEqualTo("services/attachment-service/src/test/resources/php-oracle/generate.sh");
    assertThat(header.get("image").asString()).startsWith("sha256:");
    assertThat(header.get("php").asString()).isNotBlank();
    assertThat(header.get("sources").size()).as("12 sources gardées").isEqualTo(12);
    List<JsonNode> out = new ArrayList<>();
    for (JsonNode r : doc.get("results")) {
      out.add(r);
    }
    assertThat(out).as("résultats de %s", file).isNotEmpty();
    return out;
  }

  /** Chaîne non UTF-8 (codée {@code {"b64": …}}). */
  public static boolean isBinary(JsonNode node) {
    return node != null && node.isObject() && node.has("b64");
  }

  /** Chaîne UTF-8 (échoue sur une chaîne binaire). */
  public static String str(JsonNode node) {
    assertThat(isBinary(node)).as("chaîne binaire non représentable : %s", node).isFalse();
    return node.asString();
  }

  /** Valeur produite par PHP, ou nul si l'appel a levé une exception. */
  public static JsonNode value(JsonNode result) {
    return result.get("value");
  }

  /** L'appel PHP a-t-il levé une exception ? */
  public static boolean threw(JsonNode result) {
    return result.has("exception");
  }

  /** Message de l'exception PHP. */
  public static String exceptionMessage(JsonNode result) {
    return str(result.get("message"));
  }

  /** Fichier du corpus synthétique ({@code src/test/resources/corpus/}). */
  public static Path corpus(String name) {
    try {
      return Paths.get(
          Objects.requireNonNull(PhpOracle.class.getResource("/corpus/" + name)).toURI());
    } catch (URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Description du corpus ({@code t0-corpus.json}) : nom de fichier → description. */
  public static Map<String, Object> corpusFiles() {
    return JSON.convertValue(document("t0-corpus.json").get("files"), Map.class);
  }

  /** Valeur JSON d'une entrée (chaîne, nombre, booléen, liste, table, null) convertie en Java. */
  public static Object java(JsonNode node) {
    if (node == null || node.isMissingNode() || node.isNull()) {
      return null;
    }
    return JSON.convertValue(node, Object.class);
  }
}
