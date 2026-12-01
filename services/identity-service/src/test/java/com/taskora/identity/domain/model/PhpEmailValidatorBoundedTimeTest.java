package com.taskora.identity.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Revue fa493a2, A1 : le validateur d'e-mail doit répondre en temps borné (linéaire) sur des
 * entrées adversariales, puisqu'il est atteint sans authentification par POST /api/auth/register.
 *
 * <p>Limite : 1 s pour toute une famille (environ 200 entrées de 1 à 400 octets). Un parcours
 * linéaire y passe en quelques millisecondes (board, même famille : moins de 40 µs par entrée),
 * soit une marge d'au moins 100 fois pour une JVM froide ou une CI chargée. Une expression à retour
 * arrière exponentiel la dépasse dès 45 octets (« a" » × 22 + « @ » : 0,9 s, doublement tous les 2
 * caractères), bien avant la borne de 320 octets.
 *
 * <p>En cas d'échec, le fil de calcul interrompu ne s'arrête pas (Pattern ignore l'interruption) ;
 * c'est un fil démon, libéré à la fin de la JVM de test.
 */
class PhpEmailValidatorBoundedTimeTest {
  private static final Duration FAMILY_BUDGET = Duration.ofSeconds(1);

  static List<EmailValidatorVectors.Family> families() {
    return EmailValidatorVectors.families();
  }

  static List<EmailValidatorVectors.Direct> direct() {
    return EmailValidatorVectors.direct();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("families")
  @DisplayName("SC-IDENT-003 (A1) — entrées adversariales de 1 à 400 octets : refus en temps borné")
  void adversarialFamilyIsRejectedInBoundedTime(EmailValidatorVectors.Family family) {
    List<String> inputs = family.inputs();
    assertThat(inputs.getLast().getBytes(StandardCharsets.UTF_8))
        .hasSizeGreaterThan(EmailValidatorVectors.MAX_BYTES);
    assertTimeoutPreemptively(
        FAMILY_BUDGET,
        () -> {
          for (String input : inputs) {
            assertThat(PhpEmailValidator.isValid(input)).as(input).isFalse();
          }
        },
        () -> "famille " + family + " : plus de " + FAMILY_BUDGET.toMillis() + " ms");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("direct")
  @DisplayName(
      "SC-IDENT-003 (m1) — vecteurs directs vérifiés contre PHP 8.4 (bornes, échappements)")
  void directVector(EmailValidatorVectors.Direct vector) {
    assertTimeoutPreemptively(
        FAMILY_BUDGET,
        () -> assertThat(PhpEmailValidator.isValid(vector.input())).isEqualTo(vector.valid()));
  }

  @Test
  @DisplayName("SC-IDENT-003 (m1) — les bornes 319/320/321 ont bien la taille annoncée")
  void boundVectorsHaveTheAnnouncedSize() {
    assertThat(direct())
        .filteredOn(v -> v.label().endsWith(" octets"))
        .extracting(v -> v.input().getBytes(StandardCharsets.UTF_8).length)
        .containsExactly(319, 320, 321);
  }
}
