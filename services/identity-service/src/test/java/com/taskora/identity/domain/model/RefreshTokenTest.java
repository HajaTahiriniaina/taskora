package com.taskora.identity.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-MOB-027 : forme du jeton de rafraîchissement, contrôlée avant tout accès à la base. */
class RefreshTokenTest {
  private static final String VALID = "AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZa";

  @Test
  @DisplayName("SC-MOB-027 43 caractères base64url : accepté tel quel")
  void wellFormed() {
    assertThat(RefreshToken.parse(VALID)).map(RefreshToken::value).contains(VALID);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        " ",
        "AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZ",
        "AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZaz",
        "AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZ=",
        "AZaz09+/AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZa",
        "AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZa\n",
        "AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZaz09-_AZé",
        "eyJ0eXAiOiJKV1QifQ.eyJpYXQiOjE3OTQ5MDYwMDB9.c2ln"
      })
  @DisplayName("SC-MOB-027 toute autre forme, jeton d'accès compris : refusée")
  void malformed(String raw) {
    assertThat(RefreshToken.parse(raw)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"a", "a-", "é", "=", "a\n"})
  @DisplayName("SC-MOB-027 entrée anonyme d'un million de motifs : refusée en temps borné (A16)")
  void boundedTime(String unit) {
    String raw = unit.repeat(1_000_000);

    assertTimeoutPreemptively(
        Duration.ofSeconds(1), () -> assertThat(RefreshToken.parse(raw)).isEmpty());
  }

  @Test
  @DisplayName("SC-MOB-021 ni le jeton ni son empreinte dans toString")
  void masked() {
    assertThat(new RefreshToken(VALID).toString()).doesNotContain("AZaz09");
    assertThat(new Fingerprint("abc123").toString()).doesNotContain("abc123");
  }
}
