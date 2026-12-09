package com.taskora.board.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotDMatrix;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Garde-fou T5 exécuté dans le build par défaut (sans stack), en complément de {@code
 * MirrorScopeTest} et {@code T4MirrorScopeTest} : les 3 opérations T5 du contrat sont couvertes par
 * le miroir ; {@code T5_INTENTIONAL_DIVERGENCES} est exactement la liste du §1.6 de l'ordre de
 * travail T5 ; les constantes de T1 à T4 ne contiennent aucune clé T5.
 */
class T5MirrorScopeTest {
  private static final Path CONTRACT = Path.of("../../docs/contracts/openapi/board-service.yaml");

  @Test
  @DisplayName(
      "SC-BOARD-029 (T5) — opérations du contrat hors T1, T2, T3 et T4 = exactement purgeTrashedCard, purgeTrashedList et purgeTrashedBoard, toutes trois couvertes par le miroir T5")
  void t5OperationsMirrored() {
    OpenAPI api = new OpenAPIV3Parser().read(CONTRACT.toUri().toString());
    Set<String> t5 = new HashSet<>();
    api.getPaths()
        .values()
        .forEach(p -> p.readOperations().forEach(o -> t5.add(o.getOperationId())));
    t5.removeAll(BoardMirrorCompatibilityTest.MIRRORED_OPERATIONS);
    t5.removeAll(LotDMatrix.T2_OPERATION_IDS);
    t5.removeAll(T3MirrorCompatibilityTest.T3_MIRRORED_OPERATIONS);
    t5.removeAll(T4MirrorCompatibilityTest.T4_MIRRORED_OPERATIONS);
    assertThat(t5)
        .containsExactlyInAnyOrder("purgeTrashedCard", "purgeTrashedList", "purgeTrashedBoard");
    assertThat(T5MirrorCompatibilityTest.T5_MIRRORED_OPERATIONS)
        .containsExactlyInAnyOrderElementsOf(t5);
  }

  @Test
  @DisplayName(
      "§1.6 (T5) — divergences voulues de T5 : exactement E12, D-T5-2 et B-ADR-17 (découpage en 5 000 clés) ; aucune autre ; T1 à T4 inchangées")
  void t5DivergencesAreExactlyTheDecidedOnes() {
    Map<String, String> expected =
        Map.ofEntries(
            Map.entry("E12-T5-id-non-numerique", "E12"),
            Map.entry("D-T5-2-erreurs-stockage-rejouees", "D-T5-2"),
            Map.entry("B-ADR-17-decoupage-5000-cles", "B-ADR-17"));
    assertThat(T5MirrorCompatibilityTest.T5_INTENTIONAL_DIVERGENCES)
        .containsExactlyInAnyOrderEntriesOf(expected);
    assertThat(BoardMirrorCompatibilityTest.INTENTIONAL_DIVERGENCES.keySet())
        .noneMatch(k -> k.contains("T5"));
    assertThat(T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES.keySet())
        .noneMatch(k -> k.contains("T5"));
    assertThat(T4MirrorCompatibilityTest.T4_INTENTIONAL_DIVERGENCES.keySet())
        .noneMatch(k -> k.contains("T5"));
  }
}
