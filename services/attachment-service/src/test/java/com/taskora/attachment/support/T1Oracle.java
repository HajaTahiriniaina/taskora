package com.taskora.attachment.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Lecture des sorties de l'oracle PHP de T1 ({@code t1-*.json}, produites par {@code
 * generate-t1.sh}, jamais écrites à la main). Même contrôle d'en-tête que {@link PhpOracle} (qui
 * reste réservé aux sorties de T0 produites par {@code generate.sh}, fichier de T0 non modifié).
 */
public final class T1Oracle {
  private T1Oracle() {}

  /** Résultats contrôlés d'une sortie de T1 (image, version de PHP et 12 sources gardées). */
  public static List<JsonNode> results(String file) {
    JsonNode doc = PhpOracle.document(file);
    JsonNode header = doc.get("header");
    assertThat(header.get("generator").asString())
        .as("oracle produit par generate-t1.sh (jamais écrit à la main)")
        .isEqualTo("services/attachment-service/src/test/resources/php-oracle/generate-t1.sh");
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
}
