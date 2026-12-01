package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.taskora.identity.support.ApiTestBase;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Revue fa493a2, A1 : POST /api/auth/register est public ; une adresse adversariale doit être
 * refusée (400) en temps borné, sans occuper un fil de requête.
 *
 * <p>Entrée : « a" » × 89 + « @ », 179 caractères, donc intacte après la troncature à 180 et la
 * mise en minuscules. Limite : 2 s pour la requête, après une requête d'échauffement hors mesure ;
 * une requête 400 ordinaire prend quelques millisecondes sous MockMvc. L'expression à retour
 * arrière exponentiel mettrait environ 2^89 étapes (15 s dès 53 caractères).
 */
class RegisterEmailBoundedTimeIT extends ApiTestBase {
  private static final Duration REQUEST_BUDGET = Duration.ofSeconds(2);
  private static final String INVALID = "Adresse e-mail invalide.";

  @Test
  @DisplayName(
      "SC-IDENT-003 (A1) — e-mail adversarial de 179 caractères → 400 en moins de 2 s, aucun compte")
  void adversarialEmailIsRejectedInBoundedTime() throws Exception {
    assertError(register("Camille", "pas-un-email", "motdepasse"), 400, INVALID);

    String email = "a\"".repeat(89) + "@";
    assertThat(email).hasSize(179);
    MvcResult r =
        assertTimeoutPreemptively(
            REQUEST_BUDGET,
            () -> register("Camille", email, "motdepasse"),
            "POST /api/auth/register avec une adresse adversariale : plus de 2 s");
    assertError(r, 400, INVALID);
    assertThat(count("SELECT COUNT(*) FROM identity.user_account")).isZero();
  }
}
