package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Revue fa493a2, m1 : vecteurs directs du validateur de board (sans la normalisation
 * d'InvitationEmail) et garde de non-régression sur le temps de calcul (le parcours linéaire de
 * fa493a2 a remplacé une expression à retour arrière exponentiel).
 *
 * <p>Limites : 1 s pour une famille d'environ 200 entrées de 1 à 400 octets, et 1 s pour une entrée
 * de 2 Mo passée à {@code matches} (sans la borne de 320 octets). Mesures de la revue : moins de 40
 * µs par entrée courte et au plus 27 ms par entrée de 2 Mo, soit une marge d'au moins 30 fois.
 * L'ancienne expression dépasse 1 s dès 45 octets.
 */
class PhpEmailValidatorTest {
  private static final Duration BUDGET = Duration.ofSeconds(1);
  private static final int LARGE_BYTES = 2 * 1024 * 1024;

  /** Golden d'identity rejoué sans filtre (InvitationEmailTest n'en garde qu'une partie). */
  static Stream<Arguments> golden() throws Exception {
    JsonNode cases =
        JsonMapper.builder().build().readTree(Files.readString(InvitationEmailTest.GOLDEN));
    List<Arguments> out = new ArrayList<>();
    for (JsonNode c : cases) {
      out.add(Arguments.of(c.get("input").asString(), c.get("valid").asBoolean()));
    }
    assertThat(out).as("cas du golden").hasSizeGreaterThanOrEqualTo(150);
    return out.stream();
  }

  static List<EmailValidatorVectors.Family> families() {
    return EmailValidatorVectors.families();
  }

  static List<EmailValidatorVectors.Direct> direct() {
    return EmailValidatorVectors.direct();
  }

  @ParameterizedTest(name = "[{index}] {0} → {1}")
  @MethodSource("golden")
  @DisplayName("SC-BOARD-011 (m1) — golden PHP d'identity non filtré : isValid identique à PHP")
  void sameAsPhpGolden(String input, boolean valid) {
    assertThat(PhpEmailValidator.isValid(input)).isEqualTo(valid);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("direct")
  @DisplayName(
      "SC-BOARD-011 (m1) — vecteurs directs vérifiés contre PHP 8.4 (bornes, échappements)")
  void directVector(EmailValidatorVectors.Direct vector) {
    assertTimeoutPreemptively(
        BUDGET,
        () -> assertThat(PhpEmailValidator.isValid(vector.input())).isEqualTo(vector.valid()));
  }

  @Test
  @DisplayName("SC-BOARD-011 (m1) — les bornes 319/320/321 ont bien la taille annoncée")
  void boundVectorsHaveTheAnnouncedSize() {
    assertThat(direct())
        .filteredOn(v -> v.label().endsWith(" octets"))
        .extracting(v -> v.input().getBytes(StandardCharsets.UTF_8).length)
        .containsExactly(319, 320, 321);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("families")
  @DisplayName("SC-BOARD-011 (m1) — entrées adversariales de 1 à 400 octets : refus en temps borné")
  void adversarialFamilyIsRejectedInBoundedTime(EmailValidatorVectors.Family family) {
    List<String> inputs = family.inputs();
    assertThat(inputs.getLast().getBytes(StandardCharsets.UTF_8))
        .hasSizeGreaterThan(EmailValidatorVectors.MAX_BYTES);
    assertTimeoutPreemptively(
        BUDGET,
        () -> {
          for (String input : inputs) {
            assertThat(PhpEmailValidator.isValid(input)).as(input).isFalse();
          }
        },
        () -> "famille " + family + " : plus de " + BUDGET.toMillis() + " ms");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("families")
  @DisplayName(
      "SC-BOARD-011 (m1) — entrée adversariale de 2 Mo sans la borne : matches en temps borné")
  void largeAdversarialInputIsLinear(EmailValidatorVectors.Family family) {
    String input = family.of(LARGE_BYTES / family.unit().length());
    assertThat(input.length()).isGreaterThanOrEqualTo(LARGE_BYTES - family.unit().length());
    assertTimeoutPreemptively(
        BUDGET,
        () -> assertThat(PhpEmailValidator.matches(input)).isFalse(),
        () -> "famille " + family + " sur 2 Mo : plus de " + BUDGET.toMillis() + " ms");
  }
}
