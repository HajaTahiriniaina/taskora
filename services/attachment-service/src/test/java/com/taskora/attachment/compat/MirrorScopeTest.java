package com.taskora.attachment.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.T1MirrorSeed.Case;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-ATTACH-037 — périmètre du miroir : échoue si un cas du corpus n'est ni comparé ni rattaché à
 * une divergence nommée (DV-9 à DV-13), si une divergence inconnue est invoquée, ou si le corpus ne
 * couvre pas les trois opérations (GET et HEAD de {@code /uploads}, {@code /content}) et les refus
 * (401, 404, 405, 400).
 */
@Tag("compat")
class MirrorScopeTest {
  @Test
  @DisplayName(
      "SC-ATTACH-037 — chaque cas est comparé ou rattaché à une divergence nommée du contrat")
  void everyCaseIsComparedOrNamed() {
    List<Case> cases = T1MirrorSeed.seed().cases();
    assertThat(cases).hasSizeGreaterThanOrEqualTo(30);
    for (Case c : cases) {
      assertThat(c.compared() || T1MirrorSeed.NAMED_DIVERGENCES.contains(c.divergence()))
          .as("%s : divergence « %s » non nommée", c.label(), c.divergence())
          .isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-037 — le corpus couvre GET et HEAD de /uploads et /content, les refus 401, 404, 405 et 400")
  void corpusCoversTheOperations() {
    Set<String> labels =
        T1MirrorSeed.seed().cases().stream().map(Case::label).collect(Collectors.toSet());
    assertThat(labels)
        .anyMatch(l -> l.startsWith("GET /uploads"))
        .anyMatch(l -> l.startsWith("HEAD /uploads"))
        .anyMatch(l -> l.startsWith("GET /content"))
        .anyMatch(l -> l.startsWith("HEAD /content"))
        .contains(
            "download=abc",
            "clé absente",
            "405 POST",
            "405 POST avec requête",
            "/content jeton invalide");
  }
}
