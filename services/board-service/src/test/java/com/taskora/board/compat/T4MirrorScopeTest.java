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
 * Garde-fou T4 exécuté dans le build par défaut (sans stack), en complément de {@code
 * MirrorScopeTest} (inchangé hors du commit (a)) : les 2 opérations T4 du contrat sont couvertes
 * par le miroir ; {@code T4_INTENTIONAL_DIVERGENCES} est exactement la liste du §1.6 de l'ordre de
 * travail T4 (casse de clé incluse) ; les constantes de T1, T2 et T3 ne contiennent aucune clé T4.
 */
class T4MirrorScopeTest {
  private static final Path CONTRACT = Path.of("../../docs/contracts/openapi/board-service.yaml");

  @Test
  @DisplayName(
      "SC-BOARD-029 (T4) — opérations du contrat hors T1, T2, T3 et T5 = exactement addComment et deleteComment, toutes deux couvertes par le miroir T4")
  void t4OperationsMirrored() {
    OpenAPI api = new OpenAPIV3Parser().read(CONTRACT.toUri().toString());
    Set<String> t4 = new HashSet<>();
    api.getPaths()
        .values()
        .forEach(p -> p.readOperations().forEach(o -> t4.add(o.getOperationId())));
    t4.removeAll(BoardMirrorCompatibilityTest.MIRRORED_OPERATIONS);
    t4.removeAll(LotDMatrix.T2_OPERATION_IDS);
    t4.removeAll(T3MirrorCompatibilityTest.T3_MIRRORED_OPERATIONS);
    // Opérations T5 (B-ADR-17 point 11) : vérifiées par #everyOperationMirrored et
    // T5MirrorScopeTest.
    t4.removeAll(Set.of("purgeTrashedCard", "purgeTrashedList", "purgeTrashedBoard"));
    assertThat(t4).containsExactlyInAnyOrder("addComment", "deleteComment");
    assertThat(T4MirrorCompatibilityTest.T4_MIRRORED_OPERATIONS)
        .containsExactlyInAnyOrderElementsOf(t4);
  }

  @Test
  @DisplayName(
      "§1.6 (T4) — divergences voulues de T4 : exactement E2, E12, U13, E22, U10, course storage_key, casse de clé, H1-T4 ; aucune autre ; T1, T2, T3 inchangées")
  void t4DivergencesAreExactlyTheDecidedOnes() {
    Map<String, String> expected =
        Map.ofEntries(
            Map.entry("E2-T4-suppression-refusee", "E2"),
            Map.entry("E12-T4-id-non-numerique", "E12"),
            Map.entry("U13-T4-corps-non-objet", "U13"),
            Map.entry("E22-T4-content", "E22"),
            Map.entry("U10-T4-stockage-indisponible", "U10"),
            Map.entry("COURSE-T4-storage-key", "SYMFONY-500-EN-NON-5XX"),
            Map.entry("CASSE-DE-CLE-T4", "SYMFONY-500-EN-NON-5XX"),
            Map.entry("H1-T4-nom-type-taille", "H1-T4"));
    assertThat(T4MirrorCompatibilityTest.T4_INTENTIONAL_DIVERGENCES)
        .containsExactlyInAnyOrderEntriesOf(expected);
    assertThat(T4MirrorCompatibilityTest.T4_INTENTIONAL_DIVERGENCES.keySet())
        .allMatch(k -> k.contains("T4"));
    assertThat(BoardMirrorCompatibilityTest.INTENTIONAL_DIVERGENCES.keySet())
        .noneMatch(k -> k.contains("T4"));
    assertThat(T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES.keySet())
        .noneMatch(k -> k.contains("T4"));
  }
}
