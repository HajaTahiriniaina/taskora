package com.taskora.identity.adapter.out.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.identity.domain.model.Email;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.support.LinkTokenForge;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/** Jeton d'inscription et de mot de passe : vecteur commun identity / board / front. */
class HmacLinkTokensTest {
  private static final JsonNode VECTORS = LinkTokenForge.vectors();
  private static final String SECRET = VECTORS.get("secret").asString();
  private static final HashedPassword HASH =
      new HashedPassword(VECTORS.get("passwordHash").asString());
  private static final Email CAMILLE = new Email("camille@exemple.test");
  private static final Email OTHER = new Email("autre@exemple.test");
  private static final long X = 1_800_000_000L;
  private static final Instant EXPIRES = Instant.ofEpochSecond(X);
  private static final Instant BEFORE = Instant.ofEpochSecond(X - 1);

  private final HmacLinkTokens tokens = new HmacLinkTokens(SECRET);

  private static String valid(String usage) {
    return LinkTokenForge.vectorCases("valid").stream()
        .filter(c -> usage.equals(c.get("usage").asString()))
        .findFirst()
        .orElseThrow()
        .get("token")
        .asString();
  }

  @Test
  @DisplayName("SC-PROD-101 vecteur commun : l'oracle des tests produit les jetons du vecteur")
  void testOracleMatchesVector() {
    assertThat(HexFormat.of().formatHex(LinkTokenForge.resetKey(SECRET, HASH.value())))
        .isEqualTo(VECTORS.get("resetKeyHex").asString());
    assertThat(LinkTokenForge.signup(SECRET, CAMILLE.value(), X)).isEqualTo(valid("signup"));
    assertThat(LinkTokenForge.reset(SECRET, HASH.value(), CAMILLE.value(), X))
        .isEqualTo(valid("reset"));
  }

  @Test
  @DisplayName("SC-PROD-102 vecteur commun : émission signup octet pour octet")
  void issuesSignupVector() {
    assertThat(tokens.issueSignup(CAMILLE, EXPIRES)).isEqualTo(valid("signup"));
  }

  @Test
  @DisplayName("SC-PROD-108 vecteur commun : émission reset octet pour octet")
  void issuesResetVector() {
    assertThat(tokens.issueReset(CAMILLE, HASH, EXPIRES)).isEqualTo(valid("reset"));
  }

  @Test
  @DisplayName("SC-PROD-102 vecteur commun : signup accepté jusqu'à x-1, refusé à partir de x")
  void signupExpiryBoundary() {
    String token = valid("signup");
    assertThat(tokens.isValidSignup(token, CAMILLE, BEFORE)).isTrue();
    assertThat(tokens.isValidSignup(token, CAMILLE, EXPIRES.minusMillis(1))).isTrue();
    assertThat(tokens.isValidSignup(token, CAMILLE, EXPIRES)).isFalse();
    assertThat(tokens.isValidSignup(token, CAMILLE, EXPIRES.plusSeconds(1))).isFalse();
  }

  @Test
  @DisplayName("SC-PROD-108 vecteur commun : reset accepté à x-1, refusé à x")
  void resetExpiryBoundary() {
    String token = valid("reset");
    assertThat(tokens.claimedResetEmail(token)).contains(CAMILLE.value());
    assertThat(tokens.isValidReset(token, CAMILLE, HASH, BEFORE)).isTrue();
    assertThat(tokens.isValidReset(token, CAMILLE, HASH, EXPIRES)).isFalse();
  }

  static Stream<Arguments> rejected() {
    return LinkTokenForge.vectorCases("rejected").stream()
        .map(c ->
            Arguments.of(
                c.get("case").asString(), c.get("usage").asString(), c.get("token").asString()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rejected")
  @DisplayName("SC-PROD-101 / 108 vecteur commun : jeton refusé, sans exception")
  void rejectsVector(String label, String usage, String token) {
    for (Email email : new Email[] {CAMILLE, OTHER}) {
      if ("signup".equals(usage)) {
        assertThat(tokens.isValidSignup(token, email, BEFORE)).as(label).isFalse();
      } else {
        assertThat(tokens.isValidReset(token, email, HASH, BEFORE)).as(label).isFalse();
      }
    }
    // La lecture non vérifiée ne lève jamais, quel que soit le jeton.
    tokens.claimedResetEmail(token);
  }

  @Test
  @DisplayName("SC-PROD-101 jeton valable pour un seul e-mail")
  void otherEmailRefused() {
    assertThat(tokens.isValidSignup(valid("signup"), OTHER, BEFORE)).isFalse();
    assertThat(tokens.isValidReset(valid("reset"), OTHER, HASH, BEFORE)).isFalse();
  }

  @Test
  @DisplayName("SC-PROD-108 le lien de mot de passe meurt avec le hachage ou un autre secret")
  void resetDiesWithHashOrSecret() {
    assertThat(
            tokens.isValidReset(
                valid("reset"), CAMILLE, new HashedPassword(HASH.value() + "x"), BEFORE))
        .isFalse();
    HmacLinkTokens other = new HmacLinkTokens(LinkTokenForge.SECRET);
    assertThat(other.isValidReset(valid("reset"), CAMILLE, HASH, BEFORE)).isFalse();
    assertThat(other.isValidSignup(valid("signup"), CAMILLE, BEFORE)).isFalse();
  }

  @ParameterizedTest(name = "charge {0}")
  @ValueSource(
      strings = {
        "pas du json",
        "[1]",
        "null",
        "{\"v\":1,\"p\":\"signup\",\"e\":\"camille@exemple.test\"}",
        "{\"v\":1,\"p\":\"signup\",\"x\":1800000000}",
        "{\"v\":1,\"p\":\"signup\",\"e\":\"camille@exemple.test\",\"x\":\"demain\"}"
      })
  @DisplayName("SC-PROD-101 charge bien signée mais malformée : refusée sans exception")
  void malformedPayload(String payload) {
    String token = LinkTokenForge.sign(SECRET.getBytes(StandardCharsets.UTF_8), "signup", payload);
    assertThat(tokens.isValidSignup(token, CAMILLE, BEFORE)).isFalse();
  }

  @ParameterizedTest(name = "jeton « {0} »")
  @ValueSource(strings = {"", ".", "..", "a.b", "!!!.???", "é.é", "eyJ2IjoxfQ."})
  @DisplayName("SC-PROD-101 / 108 chaîne quelconque : refusée sans exception")
  void garbage(String token) {
    assertThat(tokens.isValidSignup(token, CAMILLE, BEFORE)).isFalse();
    assertThat(tokens.isValidReset(token, CAMILLE, HASH, BEFORE)).isFalse();
    assertThat(tokens.claimedResetEmail(token)).isEmpty();
  }

  @Test
  @DisplayName("SC-PROD-105 sans secret : tout est refusé, l'émission nomme SIGNUP_INVITE_SECRET")
  void emptySecret() {
    HmacLinkTokens none = new HmacLinkTokens("");
    assertThat(none.isValidSignup(valid("signup"), CAMILLE, BEFORE)).isFalse();
    assertThat(none.isValidReset(valid("reset"), CAMILLE, HASH, BEFORE)).isFalse();
    // HMAC à clé vide : la même chose qu'une clé d'un octet nul, forgeable par n'importe qui.
    String forged =
        LinkTokenForge.sign(
            new byte[1], "signup", LinkTokenForge.payload("signup", CAMILLE.value(), X));
    assertThat(none.isValidSignup(forged, CAMILLE, BEFORE)).isFalse();
    assertThatThrownBy(() -> none.issueSignup(CAMILLE, EXPIRES))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("SIGNUP_INVITE_SECRET");
    assertThatThrownBy(() -> none.issueReset(CAMILLE, HASH, EXPIRES))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("SIGNUP_INVITE_SECRET");
  }
}
