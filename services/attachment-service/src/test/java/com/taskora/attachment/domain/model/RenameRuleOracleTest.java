package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-031 — règle de renommage (AF11) : {@code ApiController::body} et {@code requireString},
 * instructions de {@code AttachmentController::rename} extraites et exécutées, puis {@code
 * Attachment::setName} (O10, jeu R). <b>Parité stricte</b>, troncature comprise (D-ATT-7 par
 * défaut, A-ATT-10 point 1, DV-8 : à confirmer).
 *
 * <p>Le corps JSON est décodé par le test comme le ferait la couche web : la valeur de {@code name}
 * (chaîne, nombre, booléen, liste, table) est passée telle quelle ; un corps vide, invalide ou qui
 * n'est pas un objet, ou un {@code name} absent ou {@code null}, donne {@code null}.
 */
class RenameRuleOracleTest {

  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-rename.json").stream()
        .map(r -> Arguments.of(PhpOracle.str(r.get("oldName")), PhpOracle.str(r.get("body")), r));
  }

  static Object rawName(String body) {
    JsonNode tree;
    try {
      tree = PhpOracle.JSON.readTree(body);
    } catch (RuntimeException e) {
      return null;
    }
    if (tree == null || !tree.isObject() || !tree.has("name")) {
      return null;
    }
    return PhpOracle.java(tree.get("name"));
  }

  @ParameterizedTest(name = "[{index}] « {0} » ← {1}")
  @MethodSource("cases")
  @DisplayName(
      "SC-ATTACH-031 — O10 : nom final ou refus 400 « Le champ \"name\" est obligatoire. »"
          + " identiques à Symfony (parité stricte, troncature comprise)")
  void likeSymfony(String oldName, String body, JsonNode oracle) {
    RenameResult result = RenameRule.apply(oldName, rawName(body));
    if (PhpOracle.threw(oracle)) {
      assertThat(result).isEqualTo(new RenameResult.Rejected(PhpOracle.exceptionMessage(oracle)));
    } else {
      assertThat(result)
          .isEqualTo(new RenameResult.Renamed(PhpOracle.str(PhpOracle.value(oracle))));
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-031 — cas de Paul : Rapport final, final.docx, «  espace  », 300 caractères,"
          + " « nom. », « .cache » présents dans le jeu R")
  void coverage() {
    assertThat(PhpOracle.results("t0-rename.json").stream().map(r -> r.get("body").asString()))
        .contains(
            "{\"name\":\"Rapport final\"}",
            "{\"name\":\"final.docx\"}",
            "{\"name\":\"  espace  \"}",
            "{\"name\":\"nom.\"}",
            "{\"name\":\".cache\"}")
        .anyMatch(b -> b.length() > 300);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-031 — troncature à 255 points de code après l'ajout de l'extension : l'extension"
          + " peut se perdre (DV-8, parité stricte par défaut)")
  void truncationKeepsParity() {
    RenameResult result = RenameRule.apply("rapport.pdf", "c".repeat(300));
    assertThat(result).isEqualTo(new RenameResult.Renamed("c".repeat(255)));
  }
}
