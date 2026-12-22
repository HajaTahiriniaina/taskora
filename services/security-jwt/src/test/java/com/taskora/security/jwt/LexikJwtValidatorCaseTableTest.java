package com.taskora.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.security.jwt.support.MutableClock;
import com.taskora.security.jwt.support.TestKeys;
import com.taskora.security.jwt.support.TokenFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-GW-003 (unitaire) : la table de cas SC-IDENT-010 / SC-BOARD-020 (précédence A1 point 3, §8.1)
 * est rejouée contre le module, par un test neuf. Les tests d'identity ne bougent pas.
 *
 * <p>Arbitrage de Testeur : un jeton sans {@code username} est ACCEPTÉ par le module (la gateway ne
 * charge aucun compte) ; le service qui le reçoit le refuse avec son propre message, ce qui garde
 * les octets de la réponse finale identiques (identity : « Unable to find key "username"… »).
 */
class LexikJwtValidatorCaseTableTest {
  private static final String U = "camille@exemple.fr";
  private static final Instant START = Instant.parse("2026-11-26T09:00:00Z");
  private static final MutableClock CLOCK = new MutableClock(START);
  private static TestKeys keys;
  private TokenFactory tokens;
  private LexikJwtValidator validator;

  @BeforeAll
  static void generateKeys() {
    keys = TestKeys.generate();
  }

  @BeforeEach
  void setUp() {
    CLOCK.set(START);
    tokens = new TokenFactory(keys, CLOCK);
    validator = new LexikJwtValidator(keys.publicKey(), CLOCK);
  }

  private static Arguments row(
      String label, Function<TokenFactory, String> token, LexikError expected) {
    return Arguments.of(label, token, expected);
  }

  static Stream<Arguments> rejected() {
    return Stream.of(
        row("expiré", t -> t.expired(U), LexikError.EXPIRED),
        row("exp == maintenant (tolérance 0)", t -> t.expiringNow(U), LexikError.EXPIRED),
        row(
            "expiré ET signature fausse : Expired l'emporte",
            t -> t.expiredWithBadSignature(U),
            LexikError.EXPIRED),
        row("exp chaîne numérique passée", t -> t.expiredAsString(U), LexikError.EXPIRED),
        row("signature altérée", t -> t.badSignature(U), LexikError.INVALID),
        row("alg none", t -> t.algNone(U), LexikError.INVALID),
        row("HS256 signé avec la clé publique", t -> t.hs256WithPublicKey(U), LexikError.INVALID),
        row("signé par une autre clé", t -> t.signedByOtherKey(U), LexikError.INVALID),
        row("RS512 (seul RS256 accepté)", t -> t.rs512(U), LexikError.INVALID),
        row("exp absent", t -> t.withoutExp(U), LexikError.INVALID),
        row("exp chaîne non numérique", t -> t.withExp(U, "demain"), LexikError.INVALID),
        row("exp chaîne NaN", t -> t.withExp(U, "NaN"), LexikError.INVALID),
        row("exp chaîne Infinity", t -> t.withExp(U, "Infinity"), LexikError.INVALID),
        row("exp chaîne hexadécimale", t -> t.withExp(U, "0x7FFFFFFF"), LexikError.INVALID),
        row("exp chaîne vide", t -> t.withExp(U, ""), LexikError.INVALID),
        row("exp booléen", t -> t.withExp(U, Boolean.TRUE), LexikError.INVALID),
        row(
            "exp chaîne <n>d (suffixe Java)",
            t -> t.withExp(U, (START.getEpochSecond() + TokenFactory.TTL) + "d"),
            LexikError.INVALID),
        row("iat futur", t -> t.futureIat(U), LexikError.INVALID),
        row("nbf futur", t -> t.futureNbf(U), LexikError.INVALID),
        row("illisible", t -> "pas-un-jeton", LexikError.INVALID),
        row("3 parties non base64", t -> "a.b.c", LexikError.INVALID),
        row("4 parties", t -> t.valid(U) + ".x", LexikError.INVALID),
        row("2 parties", t -> "aaa.bbb", LexikError.INVALID),
        row("en-tête vide", t -> "." + t.valid(U).split("\\.")[1] + ".sig", LexikError.INVALID),
        row("vide", t -> "", LexikError.INVALID));
  }

  @ParameterizedTest(name = "{0} → {2}")
  @MethodSource("rejected")
  @DisplayName(
      "SC-GW-003 / SC-IDENT-010 — chaque variante est refusée avec le message Lexik attendu")
  void rejects(String label, Function<TokenFactory, String> token, LexikError expected) {
    JwtValidation result = validator.validate(token.apply(tokens));

    assertThat(result)
        .isInstanceOfSatisfying(
            JwtValidation.Rejected.class, r -> assertThat(r.error()).isEqualTo(expected));
  }

  @Test
  @DisplayName("SC-GW-003 — expiré avec iat futur : Expired l'emporte (précédence A1 point 3)")
  void expiredWinsOverFutureIat() {
    Map<String, Object> c = tokens.symfonyClaims(U);
    c.put("iat", CLOCK.epochSecond() + 100);
    c.put("exp", CLOCK.epochSecond() - 1);
    String t = tokens.rs256(TokenFactory.lexikHeader(), c, keys.privateKey());

    assertThat(validator.validate(t))
        .isInstanceOfSatisfying(
            JwtValidation.Rejected.class, r -> assertThat(r.error()).isEqualTo(LexikError.EXPIRED));
  }

  @Test
  @DisplayName(
      "SC-GW-003 — alg ≠ RS256 est refusé AVANT la vérification de signature (INVALID, pas EXPIRED)")
  void algIsCheckedBeforeSignatureOnNonExpiredToken() {
    assertThat(validator.validate(tokens.rs512(U)))
        .isInstanceOfSatisfying(
            JwtValidation.Rejected.class, r -> assertThat(r.error()).isEqualTo(LexikError.INVALID));
  }

  @Test
  @DisplayName("SC-GW-003 — jeton Symfony valide (sans uid) accepté, expiration restituée")
  void acceptsSymfonyToken() {
    JwtValidation result = validator.validate(tokens.valid(U));

    assertThat(result)
        .isInstanceOfSatisfying(
            JwtValidation.Valid.class,
            v -> {
              assertThat(v.username()).isEqualTo(U);
              assertThat(v.expiresAt())
                  .isEqualTo(Instant.ofEpochSecond(START.getEpochSecond() + TokenFactory.TTL));
            });
  }

  @Test
  @DisplayName("SC-GW-003 — jeton identity (avec uid) accepté")
  void acceptsIdentityToken() {
    assertThat(validator.validate(tokens.withUid(U, 4)))
        .isInstanceOfSatisfying(
            JwtValidation.Valid.class, v -> assertThat(v.username()).isEqualTo(U));
  }

  @Test
  @DisplayName(
      "SC-GW-003 — exp en chaîne numérique valide (is_numeric PHP, lcobucci) accepté (E14)")
  void acceptsNumericStringExp() {
    String exp = String.valueOf(START.getEpochSecond() + TokenFactory.TTL);

    assertThat(validator.validate(tokens.withExp(U, exp))).isInstanceOf(JwtValidation.Valid.class);
    assertThat(validator.validate(tokens.withExp(U, " " + exp + " ")))
        .as("espaces ASCII de tête et de fin tolérés par is_numeric")
        .isInstanceOf(JwtValidation.Valid.class);
  }

  @Test
  @DisplayName(
      "SC-GW-003 — jeton sans username accepté par le module (le service le refuse lui-même)")
  void acceptsTokenWithoutUsername() {
    assertThat(validator.validate(tokens.withoutUsername()))
        .isInstanceOf(JwtValidation.Valid.class);
  }

  @Test
  @DisplayName(
      "SC-GW-003 — tolérance 0 s : exp = maintenant + 1 accepté, refusé une seconde plus tard")
  void zeroLeeway() {
    Map<String, Object> c = tokens.symfonyClaims(U);
    c.put("exp", CLOCK.epochSecond() + 1);
    String t = tokens.rs256(TokenFactory.lexikHeader(), c, keys.privateKey());

    assertThat(validator.validate(t)).isInstanceOf(JwtValidation.Valid.class);
    CLOCK.advance(Duration.ofSeconds(1));
    assertThat(validator.validate(t))
        .isInstanceOfSatisfying(
            JwtValidation.Rejected.class, r -> assertThat(r.error()).isEqualTo(LexikError.EXPIRED));
  }

  @Test
  @DisplayName(
      "SC-GW-003 — iat = maintenant + 1 : INVALID (tolérance 0) ; iat = maintenant : accepté")
  void iatBoundary() {
    Map<String, Object> future = tokens.symfonyClaims(U);
    future.put("iat", CLOCK.epochSecond() + 1);
    Map<String, Object> present = tokens.symfonyClaims(U);
    present.put("iat", CLOCK.epochSecond());

    assertThat(
            validator.validate(tokens.rs256(TokenFactory.lexikHeader(), future, keys.privateKey())))
        .isInstanceOfSatisfying(
            JwtValidation.Rejected.class, r -> assertThat(r.error()).isEqualTo(LexikError.INVALID));
    assertThat(
            validator.validate(
                tokens.rs256(TokenFactory.lexikHeader(), present, keys.privateKey())))
        .isInstanceOf(JwtValidation.Valid.class);
  }

  @Test
  @DisplayName("SC-GW-003 — nbf = maintenant accepté, nbf = maintenant + 1 refusé")
  void nbfBoundary() {
    Map<String, Object> ok = tokens.symfonyClaims(U);
    ok.put("nbf", CLOCK.epochSecond());

    assertThat(validator.validate(tokens.rs256(TokenFactory.lexikHeader(), ok, keys.privateKey())))
        .isInstanceOf(JwtValidation.Valid.class);
    assertThat(validator.validate(tokens.futureNbf(U)))
        .isInstanceOfSatisfying(
            JwtValidation.Rejected.class, r -> assertThat(r.error()).isEqualTo(LexikError.INVALID));
  }

  @Test
  @DisplayName("SC-GW-003 — la validation suit l'horloge injectée, pas l'heure système")
  void followsInjectedClock() {
    String t = tokens.valid(U);
    CLOCK.set(START.plus(Duration.ofSeconds(TokenFactory.TTL)));

    assertThat(validator.validate(t))
        .isInstanceOfSatisfying(
            JwtValidation.Rejected.class, r -> assertThat(r.error()).isEqualTo(LexikError.EXPIRED));
  }
}
