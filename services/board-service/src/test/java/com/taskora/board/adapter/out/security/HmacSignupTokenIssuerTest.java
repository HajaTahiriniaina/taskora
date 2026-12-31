package com.taskora.board.adapter.out.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.SignupTokens;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-PROD-106 : émission du jeton {@code signup}, vecteur commun identity / board / front. */
class HmacSignupTokenIssuerTest {
  private static final JsonNode VECTORS = SignupTokens.vectors();

  @Test
  @DisplayName("SC-PROD-106 vecteur commun : émission signup octet pour octet")
  void issuesSignupVector() {
    HmacSignupTokenIssuer issuer = new HmacSignupTokenIssuer(VECTORS.get("secret").asString());
    int checked = 0;
    for (JsonNode c : VECTORS.get("valid")) {
      if ("signup".equals(c.get("usage").asString())) {
        assertThat(
                issuer.issue(
                    c.get("email").asString(), Instant.ofEpochSecond(c.get("expiresAt").asLong())))
            .contains(c.get("token").asString());
        checked++;
      }
    }
    assertThat(checked).isPositive();
  }

  @Test
  @DisplayName("SC-PROD-106 sans secret : aucun jeton, aucune exception")
  void emptySecret() {
    assertThat(
            new HmacSignupTokenIssuer("")
                .issue("camille@exemple.test", Instant.ofEpochSecond(1_800_000_000L)))
        .isEmpty();
  }
}
