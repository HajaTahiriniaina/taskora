package com.taskora.attachment.adapter.out.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.attachment.application.port.out.VerifiedToken;
import com.taskora.attachment.domain.exception.TokenRejectedException;
import com.taskora.attachment.domain.exception.TokenRejection;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-039 (critique) — {@link NimbusTokenVerifier} : format Lexik, horloge fixe, paire RSA
 * générée à l'exécution.
 */
class NimbusTokenVerifierTest {
  private static final long NOW = 1_796_000_000L;
  private static final long EXP = NOW + 3600;
  private static final String RS256 = "{\"alg\":\"RS256\",\"typ\":\"JWT\"}";
  private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
  private static KeyPair pair;

  private final Clock clock = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);
  private final AtomicInteger keyReads = new AtomicInteger();
  private final NimbusTokenVerifier verifier =
      new NimbusTokenVerifier(
          () -> {
            keyReads.incrementAndGet();
            return (RSAPublicKey) pair.getPublic();
          },
          clock);

  @BeforeAll
  static void keys() throws GeneralSecurityException {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    pair = generator.generateKeyPair();
  }

  private static String encode(String json) {
    return B64.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  private static String signed(String header, String claims) {
    String input = encode(header) + "." + encode(claims);
    try {
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(pair.getPrivate());
      signature.update(input.getBytes(StandardCharsets.US_ASCII));
      return input + "." + B64.encodeToString(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private VerifiedToken verify(String claims) {
    return verifier.verify(signed(RS256, claims));
  }

  private void assertRejected(String token, TokenRejection reason) {
    assertThatThrownBy(() -> verifier.verify(token))
        .isInstanceOfSatisfying(
            TokenRejectedException.class, e -> assertThat(e.rejection()).isEqualTo(reason));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — jeton valide : uid et username ; clé publique lue une seule fois, au premier"
          + " jeton")
  void validToken() {
    assertThat(keyReads).hasValue(0);
    String claims =
        "{\"exp\":"
            + EXP
            + ",\"iat\":"
            + NOW
            + ",\"nbf\":"
            + NOW
            + ",\"uid\":42,"
            + "\"username\":\"a@exemple.test\"}";
    assertThat(verify(claims)).isEqualTo(new VerifiedToken(42, "a@exemple.test"));
    assertThat(verify(claims)).isEqualTo(new VerifiedToken(42, "a@exemple.test"));
    assertThat(keyReads).hasValue(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — sans uid ni username : revendications nulles ; username non textuel converti")
  void optionalClaims() {
    assertThat(verify("{\"exp\":" + EXP + "}")).isEqualTo(new VerifiedToken(null, null));
    assertThat(verify("{\"exp\":" + EXP + ",\"username\":7}"))
        .isEqualTo(new VerifiedToken(null, "7"));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(strings = {"", "abc", "a.b", "a.b.c.d", ".b.c", "a..c"})
  @DisplayName("SC-ATTACH-039 — forme autre que trois segments à en-tête et corps : INVALID")
  void malformed(String token) {
    assertRejected(token, TokenRejection.INVALID);
  }

  @Test
  @DisplayName("SC-ATTACH-039 — en-tête ou corps qui n'est pas un objet JSON : INVALID")
  void notJson() {
    assertRejected(encode("pas du json") + "." + encode("{}") + ".x", TokenRejection.INVALID);
    assertRejected(encode(RS256) + "." + encode("[1]") + ".x", TokenRejection.INVALID);
    assertRejected("***." + encode("{}") + ".x", TokenRejection.INVALID);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-039 — now ≥ exp : EXPIRED, qui l'emporte sur la signature, l'alg et l'iat futur")
  void expired() {
    assertRejected(signed(RS256, "{\"exp\":" + NOW + "}"), TokenRejection.EXPIRED);
    String claims = "{\"exp\":" + (NOW - 1) + ",\"iat\":" + (NOW + 60) + "}";
    assertRejected(
        encode("{\"alg\":\"none\"}") + "." + encode(claims) + ".", TokenRejection.EXPIRED);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(strings = {"\"1796003600\"", "\" 1796003600 \"", "\"+1.796004e9\"", "1796003600.5"})
  @DisplayName("SC-ATTACH-039 — exp numérique au sens de PHP (nombre ou chaîne) accepté")
  void numericExp(String exp) {
    assertThat(verify("{\"exp\":" + exp + "}")).isNotNull();
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(
      strings = {
        "{}",
        "{\"exp\":null}",
        "{\"exp\":true}",
        "{\"exp\":\"demain\"}",
        "{\"exp\":\"1796003600d\"}",
        "{\"exp\":\"0x7FFFFFFF\"}",
        "{\"exp\":\"NaN\"}",
        "{\"exp\":\"Infinity\"}",
        "{\"exp\":\"1e999\"}"
      })
  @DisplayName("SC-ATTACH-039 — exp absent, non numérique ou non fini : INVALID")
  void invalidExp(String claims) {
    assertRejected(signed(RS256, claims), TokenRejection.INVALID);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(strings = {"\"iat\":1796000001", "\"nbf\":1796000001", "\"nbf\":\"x\""})
  @DisplayName("SC-ATTACH-039 — iat ou nbf futur (tolérance 0 s) ou illisible : INVALID")
  void futureDates(String claim) {
    assertRejected(signed(RS256, "{\"exp\":" + EXP + "," + claim + "}"), TokenRejection.INVALID);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @CsvSource(
      delimiter = '|',
      value = {"{\"alg\":\"HS256\"}", "{\"alg\":\"RS512\"}", "{\"alg\":\"none\"}", "{}"})
  @DisplayName("SC-ATTACH-039 — alg autre que RS256 : INVALID sans lire la clé")
  void otherAlgorithm(String header) {
    assertRejected(signed(header, "{\"exp\":" + EXP + "}"), TokenRejection.INVALID);
    assertThat(keyReads).hasValue(0);
  }

  @Test
  @DisplayName("SC-ATTACH-039 — signature fausse, vide ou illisible : INVALID")
  void badSignature() {
    String token = signed(RS256, "{\"exp\":" + EXP + "}");
    String input = token.substring(0, token.lastIndexOf('.'));
    assertRejected(input + "." + B64.encodeToString(new byte[256]), TokenRejection.INVALID);
    assertRejected(input + ".", TokenRejection.INVALID);
  }

  @ParameterizedTest(name = "[{index}] uid {0}")
  @ValueSource(strings = {"0", "-3", "1.5", "2147483648", "\"42\"", "true"})
  @DisplayName("SC-ATTACH-039 — uid qui n'est pas un entier positif de 32 bits : INVALID")
  void invalidUid(String uid) {
    assertRejected(
        signed(RS256, "{\"exp\":" + EXP + ",\"uid\":" + uid + "}"), TokenRejection.INVALID);
  }

  @Test
  @DisplayName("SC-ATTACH-039 — uid : bornes 1 et 2147483647 acceptées")
  void uidBounds() {
    assertThat(verify("{\"exp\":" + EXP + ",\"uid\":1}").uid()).isEqualTo(1);
    assertThat(verify("{\"exp\":" + EXP + ",\"uid\":2147483647}").uid())
        .isEqualTo(Integer.MAX_VALUE);
  }
}
