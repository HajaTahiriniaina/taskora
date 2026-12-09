package com.taskora.board.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotDMatrix;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Garde-fou exécuté dans le build par défaut (sans stack, comme MirrorScopeTest d'identity) :
 * chaque opération T1 du contrat est couverte par le miroir ; la liste des divergences voulues est
 * exactement celle de l'ordre de travail §1.4 ; aucun corps du miroir ne relève d'une divergence
 * (U13, E22, E23).
 */
class MirrorScopeTest {
  private static final Path CONTRACT = Path.of("../../docs/contracts/openapi/board-service.yaml");

  @Test
  @DisplayName(
      "SC-BOARD-029 — chaque opération du contrat (12 de T1, 22 de T2, 10 de T3, 2 de T4, 3 de T5)"
          + " est couverte par le miroir")
  void everyOperationMirrored() {
    OpenAPI api = new OpenAPIV3Parser().read(CONTRACT.toUri().toString());
    Set<String> ops = new HashSet<>();
    api.getPaths()
        .values()
        .forEach(p -> p.readOperations().forEach(o -> ops.add(o.getOperationId())));
    Set<String> mirrored = new HashSet<>(BoardMirrorCompatibilityTest.MIRRORED_OPERATIONS);
    mirrored.addAll(T2MirrorCompatibilityTest.T2_MIRRORED_OPERATIONS);
    mirrored.addAll(T3MirrorCompatibilityTest.T3_MIRRORED_OPERATIONS);
    mirrored.addAll(T4MirrorCompatibilityTest.T4_MIRRORED_OPERATIONS);
    mirrored.addAll(T5MirrorCompatibilityTest.T5_MIRRORED_OPERATIONS);
    assertThat(BoardMirrorCompatibilityTest.MIRRORED_OPERATIONS).hasSize(12);
    assertThat(T2MirrorCompatibilityTest.T2_MIRRORED_OPERATIONS).hasSize(22);
    assertThat(T3MirrorCompatibilityTest.T3_MIRRORED_OPERATIONS).hasSize(10);
    assertThat(T4MirrorCompatibilityTest.T4_MIRRORED_OPERATIONS).hasSize(2);
    assertThat(T5MirrorCompatibilityTest.T5_MIRRORED_OPERATIONS).hasSize(3);
    assertThat(mirrored).containsExactlyInAnyOrderElementsOf(ops);
  }

  @Test
  @DisplayName(
      "SC-BOARD-029 (T2) — chaque opération T2 du contrat est couverte par le miroir ou listée dans INTENTIONAL_DIVERGENCES")
  void everyT2OperationMirroredOrListedAsDivergence() {
    OpenAPI api = new OpenAPIV3Parser().read(CONTRACT.toUri().toString());
    Set<String> t2 = new HashSet<>();
    api.getPaths()
        .values()
        .forEach(p ->
            p.readOperations()
                .forEach(o -> {
                  if (LotDMatrix.T2_OPERATION_IDS.contains(o.getOperationId())) {
                    t2.add(o.getOperationId());
                  }
                }));
    assertThat(t2).hasSize(22);
    assertThat(T2MirrorCompatibilityTest.T2_MIRRORED_OPERATIONS)
        .as("opérations T2 couvertes par le miroir")
        .containsAll(t2);
  }

  /** Divergences de T1 (inchangées) : clé → référence. */
  private static final Map<String, String> T1_DIVERGENCES =
      Map.of(
          "U13-corps-non-objet", "U13",
          "E12-id-non-numerique", "E12",
          "E22-types-texte", "E22",
          "E23-types-booleens", "E23",
          "E28-enumeration-comptes", "E28",
          "CONCURRENCE-409", "CONCURRENCE");

  /** Divergences de T2 : ordre de travail T2 §1.4, une entrée par cas. */
  private static final Map<String, String> T2_DIVERGENCES =
      Map.ofEntries(
          Map.entry("U13-T2-corps-non-objet", "U13"),
          Map.entry("E12-T2-id-non-numerique", "E12"),
          Map.entry("E22-T2-title", "E22"),
          Map.entry("E22-T2-description", "E22"),
          Map.entry("E22-T2-color", "E22"),
          Map.entry("E22-T2-cover", "E22"),
          Map.entry("E22-T2-ids", "E22"),
          Map.entry("E23-T2-completed", "E23"),
          Map.entry("E8-T2-dueDate-invalide", "E8"),
          Map.entry("E27-T2-liste-autre-tableau", "E27"),
          Map.entry("E28-T2-assignation-inexistant", "E28"),
          Map.entry("E31-T2-dueDate-relue", "E31"),
          Map.entry("E31-T2-filtres-due", "E31"),
          Map.entry("E32-T2-meme-echeance", "E32"));

  @Test
  @DisplayName(
      "§1.4 — divergences voulues : celles de T1 inchangées plus U13, E12, E22 (title, description, color, cover, ids), E23, E8, E27, E28, E31 (valeur relue, filtres due), E32 ; rien d'autre (E1 comparé, U8-a ; « E33 » retirée : Symfony répond 400, board-service le reproduit, revue T2 B2)")
  void divergencesAreExactlyTheDecidedOnes() {
    Map<String, String> expected = new LinkedHashMap<>(T1_DIVERGENCES);
    expected.putAll(T2_DIVERGENCES);
    assertThat(BoardMirrorCompatibilityTest.INTENTIONAL_DIVERGENCES)
        .containsExactlyInAnyOrderEntriesOf(expected);
    assertThat(Set.copyOf(BoardMirrorCompatibilityTest.INTENTIONAL_DIVERGENCES.values()))
        .containsExactlyInAnyOrder(
            "U13", "E12", "E22", "E23", "E28", "CONCURRENCE", "E8", "E27", "E31", "E32");
    assertThat(BoardMirrorCompatibilityTest.INTENTIONAL_DIVERGENCES.keySet())
        .noneMatch(k -> k.startsWith("E1-"))
        .noneMatch(k -> k.startsWith("E33"));
  }

  @Test
  @DisplayName(
      "C3 — normalisation des jumeaux : seul l'id racine est remplacé, aucun id imbriqué touché")
  void normalizedTouchesOnlyRootId() {
    JsonMapper json = JsonMapper.builder().build();
    JsonNode board =
        BoardMirrorCompatibilityTest.normalized(
            json.readTree("{\"id\":7,\"members\":[{\"id\":7},{\"id\":8}]}"), 7);
    assertThat(board.get("id").asString()).isEqualTo("<jumeau>");
    assertThat(board.get("members").get(0).get("id").asInt()).isEqualTo(7);
    assertThat(board.get("members").get(1).get("id").asInt()).isEqualTo(8);
    JsonNode added = json.readTree("{\"status\":\"added\",\"member\":{\"id\":7}}");
    assertThat(BoardMirrorCompatibilityTest.normalized(added, 7)).isEqualTo(added);
  }

  @Test
  @DisplayName(
      "U13, E22, E23, E8 — les corps du miroir de T2 sont des objets aux types conformes (aucun cas divergent joué)")
  void t2MirrorBodiesAvoidDivergences() {
    JsonMapper json = JsonMapper.builder().build();
    for (String raw : T2MirrorCompatibilityTest.MIRROR_BODIES) {
      JsonNode n = json.readTree(raw.replace("%d", "1"));
      assertThat(n.isObject()).as("U13 : %s", raw).isTrue();
      for (String text : new String[] {"title", "description", "color", "cover"}) {
        if (n.has(text) && !n.get(text).isNull()) {
          assertThat(n.get(text).isString()).as("E22 : %s", raw).isTrue();
        }
      }
      if (n.has("color") && n.get("color").isString()) {
        assertThat(n.get("color").asString().length())
            .as("E22 : couleur trop longue %s", raw)
            .isLessThanOrEqualTo(20);
      }
      if (n.has("cover") && n.get("cover").isString()) {
        assertThat(n.get("cover").asString().length())
            .as("E22 : couverture trop longue %s", raw)
            .isLessThanOrEqualTo(20);
      }
      if (n.has("ids")) {
        assertThat(n.get("ids").isArray()).as("E22 : %s", raw).isTrue();
      }
      if (n.has("completed")) {
        assertThat(n.get("completed").isBoolean()).as("E23 : %s", raw).isTrue();
      }
      if (n.has("dueDate")) {
        assertThat(n.get("dueDate").isNull())
            .as("E8 / E31 : seule l'échéance nulle est jouée : %s", raw)
            .isTrue();
      }
    }
  }

  @Test
  @DisplayName("U13, E22, E23 — les corps du miroir sont des objets aux types conformes")
  void mirrorBodiesAvoidDivergences() {
    JsonMapper json = JsonMapper.builder().build();
    for (String raw : BoardMirrorCompatibilityTest.MIRROR_BODIES) {
      JsonNode n = json.readTree(raw.replace("%s", "x@exemple.test"));
      assertThat(n.isObject()).as("U13 : %s", raw).isTrue();
      for (String text : new String[] {"title", "description", "email"}) {
        if (n.has(text)) {
          assertThat(n.get(text).isString()).as("E22 : %s", raw).isTrue();
        }
      }
      for (String bool : new String[] {"withDefaults", "showCardNumbers"}) {
        if (n.has(bool)) {
          assertThat(n.get(bool).isBoolean()).as("E23 : %s", raw).isTrue();
        }
      }
    }
  }

  // ====================================================================== T3 (B-ADR-15)

  /** Les 10 opérations T3 attendues du contrat. */
  private static final Set<String> T3_OPERATION_IDS =
      Set.of(
          "createLabel",
          "updateLabel",
          "deleteLabel",
          "createCustomField",
          "updateCustomField",
          "deleteCustomField",
          "setCustomValue",
          "addChecklistItem",
          "updateChecklistItem",
          "deleteChecklistItem");

  @Test
  @DisplayName(
      "SC-BOARD-029 (T3) — chaque opération T3 du contrat est couverte par le miroir ou listée"
          + " dans T3_INTENTIONAL_DIVERGENCES ; contrat = T1 ∪ T2 ∪ T3 ∪ T4 ∪ T5 (les 2 opérations T4"
          + " et les 3 opérations T5 retirées avant la comparaison)")
  void everyT3OperationMirroredOrListedAsDivergence() {
    OpenAPI api = new OpenAPIV3Parser().read(CONTRACT.toUri().toString());
    Set<String> all = new HashSet<>();
    api.getPaths()
        .values()
        .forEach(p -> p.readOperations().forEach(o -> all.add(o.getOperationId())));
    Set<String> t3 = new HashSet<>(all);
    t3.removeAll(BoardMirrorCompatibilityTest.MIRRORED_OPERATIONS);
    t3.removeAll(LotDMatrix.T2_OPERATION_IDS);
    // Opérations T4 (B-ADR-16 point 11) : vérifiées par #everyOperationMirrored et les méthodes T4.
    t3.removeAll(Set.of("addComment", "deleteComment"));
    // Opérations T5 (B-ADR-17 point 11) : vérifiées par #everyOperationMirrored et
    // T5MirrorScopeTest.
    t3.removeAll(Set.of("purgeTrashedCard", "purgeTrashedList", "purgeTrashedBoard"));
    assertThat(t3).containsExactlyInAnyOrderElementsOf(T3_OPERATION_IDS);
    assertThat(T3MirrorCompatibilityTest.T3_MIRRORED_OPERATIONS)
        .as("opérations T3 couvertes par le miroir")
        .containsExactlyInAnyOrderElementsOf(T3_OPERATION_IDS);
  }

  @Test
  @DisplayName(
      "§1.6 (T3) — divergences voulues de T3 : exactement U13, E12, E22 (name, content, color"
          + " d'étiquette, options), E23 (showOnCard, done), E25, E26 (valeur identique, effacement"
          + " sans valeur), 500 de Symfony (nombre infini, date illisible), H1, H2 ; aucune H4 ; T1"
          + " et T2 inchangées")
  void t3DivergencesAreExactlyTheDecidedOnes() {
    Map<String, String> expected =
        Map.ofEntries(
            Map.entry("U13-T3-corps-non-objet", "U13"),
            Map.entry("E12-T3-id-non-numerique", "E12"),
            Map.entry("E22-T3-name", "E22"),
            Map.entry("E22-T3-content", "E22"),
            Map.entry("E22-T3-label-color", "E22"),
            Map.entry("E22-T3-options", "E22"),
            Map.entry("E23-T3-showOnCard", "E23"),
            Map.entry("E23-T3-done", "E23"),
            Map.entry("E25-T3-position-apres-suppression", "E25"),
            Map.entry("E26-T3-valeur-identique", "E26"),
            Map.entry("E26-T3-effacement-sans-valeur", "E26"),
            Map.entry("PHP500-T3-nombre-infini", "SYMFONY-500-EN-400"),
            Map.entry("PHP500-T3-date-illisible", "SYMFONY-500-EN-400"),
            Map.entry("H1-T3-value-types", "H1"),
            Map.entry("H2-T3-dates-hors-iso", "H2"));
    assertThat(T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES)
        .containsExactlyInAnyOrderEntriesOf(expected);
    assertThat(T3MirrorCompatibilityTest.T3_INTENTIONAL_DIVERGENCES.keySet())
        .allMatch(k -> k.contains("-T3-"))
        .noneMatch(k -> k.startsWith("H4-"))
        .noneMatch(k -> k.startsWith("H5"))
        .noneMatch(k -> k.startsWith("E1-"));
    assertThat(BoardMirrorCompatibilityTest.INTENTIONAL_DIVERGENCES.keySet())
        .noneMatch(k -> k.contains("-T3-"));
  }

  @Test
  @DisplayName(
      "U13, E22, E23, E25, E26, H1, H2 — les corps du miroir de T3 sont des objets aux types"
          + " conformes (aucun cas divergent joué)")
  void t3MirrorBodiesAvoidDivergences() {
    JsonMapper json = JsonMapper.builder().build();
    for (String raw : T3MirrorCompatibilityTest.T3_MIRROR_BODIES) {
      JsonNode n = json.readTree(raw.replace("%s", "x"));
      assertThat(n.isObject()).as("U13 : %s", raw).isTrue();
      for (String text : new String[] {"name", "content", "color"}) {
        if (n.has(text) && !n.get(text).isNull()) {
          assertThat(n.get(text).isString()).as("E22 : %s", raw).isTrue();
        }
      }
      if (n.has("color") && n.get("color").isString()) {
        assertThat(n.get("color").asString().codePointCount(0, n.get("color").asString().length()))
            .as("E22 : couleur trop longue %s", raw)
            .isLessThanOrEqualTo(20);
      }
      if (n.has("options") && !n.get("options").isNull()) {
        assertThat(n.get("options").isArray()).as("E22 : %s", raw).isTrue();
        for (JsonNode o : n.get("options")) {
          assertThat(o.isObject()).as("E22 (H3) : %s", raw).isTrue();
          for (String k : new String[] {"id", "label", "color"}) {
            if (o.has(k) && !o.get(k).isNull()) {
              assertThat(o.get(k).isString()).as("E22 (H3) : %s", raw).isTrue();
            }
          }
          assertThat(o.has("id") && o.get("id").isString())
              .as("ids d'options explicites (jumeaux comparables) : %s", raw)
              .isTrue();
        }
      }
      for (String bool : new String[] {"showOnCard", "done"}) {
        if (n.has(bool)) {
          assertThat(n.get(bool).isBoolean()).as("E23 : %s", raw).isTrue();
        }
      }
      if (n.has("value")) {
        JsonNode v = n.get("value");
        assertThat(v.isNull() || v.isString() || v.isBoolean() || v.isIntegralNumber())
            .as("H1 : %s", raw)
            .isTrue();
      }
    }
  }
}
