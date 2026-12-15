package com.taskora.notification.adapter.out.push;

import static com.taskora.notification.support.EcKeys.b64;
import static com.taskora.notification.support.EcKeys.unb64;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.notification.support.EcKeys;
import com.taskora.notification.support.VapidJwt;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** SC-NOTIF-013 — JWT ES256 et en-tête {@code Authorization} (RFC 8292, N-ADR-4). */
class VapidJwtTest {
  private static final EcKeys.VapidStrings PAIR = EcKeys.VapidStrings.generate();
  private static final String SUBJECT = "mailto:push@exemple.test";
  private static final long T0 = 1_797_000_000L;

  private static VapidJwtSigner signer(Clock clock) {
    return new VapidJwtSigner(VapidKeys.of(PAIR.publicKey(), PAIR.privateKey()), SUBJECT, clock);
  }

  private static VapidJwtSigner fixed() {
    return signer(Clock.fixed(Instant.ofEpochSecond(T0, 900_000_000L), ZoneOffset.UTC));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-013 en-tête et revendications exacts, exp = + 12 h, signature vérifiée, k = clé"
          + " publique")
  void exactForm() {
    VapidJwt jwt =
        VapidJwt.parse(fixed().authorization("https://fcm.googleapis.com/fcm/send/abc?x=1"));
    assertThat(jwt.header()).isEqualTo("{\"typ\":\"JWT\",\"alg\":\"ES256\"}");
    assertThat(jwt.claims())
        .isEqualTo(
            "{\"aud\":\"https://fcm.googleapis.com\",\"exp\":"
                + (T0 + 43_200)
                + ",\"sub\":\""
                + SUBJECT
                + "\"}");
    assertThat(jwt.k()).isEqualTo(PAIR.publicKey());
    assertThat(jwt.verifies(PAIR.publicKey())).isTrue();
    assertThat(jwt.verifies(EcKeys.VapidStrings.generate().publicKey())).isFalse();
  }

  @Test
  @DisplayName("SC-NOTIF-013 aud = schéma et hôte tel qu'écrit, sans chemin")
  void audienceKeepsHostCase() {
    VapidJwt jwt = VapidJwt.parse(fixed().authorization("https://FCM.GoogleApis.com/a/b"));
    assertThat(jwt.claims()).contains("\"aud\":\"https://FCM.GoogleApis.com\"");
  }

  @Test
  @DisplayName("SC-NOTIF-013 exp dans [t0 + 43 200, t1 + 43 200] avec l'horloge réelle")
  void expiryRange() {
    long before = Instant.now().getEpochSecond();
    String header = signer(Clock.systemUTC()).authorization("https://web.push.apple.com/x");
    long after = Instant.now().getEpochSecond();
    JsonNode claims = JsonMapper.builder().build().readTree(VapidJwt.parse(header).claims());
    assertThat(claims.get("exp").asLong()).isBetween(before + 43_200, after + 43_200);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-013 clés d'app:push:keys lues telles quelles : la clé exposée est la chaîne"
          + " configurée")
  void publicKeyUnchanged() {
    VapidKeys keys = VapidKeys.of(PAIR.publicKey(), PAIR.privateKey());
    assertThat(keys.publicKey()).isEqualTo(PAIR.publicKey());
    assertThat(EcKeys.raw(keys.publicPoint())).isEqualTo(unb64(PAIR.publicKey()));
    assertThat(EcKeys.raw(keys.privateKey())).isEqualTo(unb64(PAIR.privateKey()));
    assertThat(keys.toString()).doesNotContain(PAIR.privateKey()).doesNotContain(PAIR.publicKey());
  }

  static Stream<Arguments> invalidPairs() {
    byte[] pub = unb64(PAIR.publicKey());
    byte[] priv = unb64(PAIR.privateKey());
    byte[] offCurve = pub.clone();
    offCurve[64] ^= 1;
    byte[] compressedPrefix = pub.clone();
    compressedPrefix[0] = 2;
    return Stream.of(
        Arguments.of("publique de 64 octets", b64(Arrays.copyOf(pub, 64)), b64(priv)),
        Arguments.of("publique de 66 octets", b64(Arrays.copyOf(pub, 66)), b64(priv)),
        Arguments.of("préfixe autre que 0x04", b64(compressedPrefix), b64(priv)),
        Arguments.of("point hors de la courbe", b64(offCurve), b64(priv)),
        Arguments.of(
            "publique avec remplissage", Base64.getUrlEncoder().encodeToString(pub), b64(priv)),
        Arguments.of(
            "publique en base64 standard", Base64.getEncoder().encodeToString(pub), b64(priv)),
        Arguments.of("privée de 31 octets", b64(pub), b64(Arrays.copyOf(priv, 31))),
        Arguments.of("privée de 33 octets", b64(pub), b64(Arrays.copyOf(priv, 33))),
        Arguments.of("privée nulle", b64(pub), b64(new byte[32])),
        Arguments.of("privée au-delà de l'ordre", b64(pub), b64(filled(32, (byte) 0xff))),
        Arguments.of("paire incohérente", b64(pub), EcKeys.VapidStrings.generate().privateKey()));
  }

  private static byte[] filled(int length, byte value) {
    byte[] b = new byte[length];
    Arrays.fill(b, value);
    return b;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidPairs")
  @DisplayName("SC-NOTIF-013 clés invalides refusées, message sans valeur")
  void invalid(String label, String publicKey, String privateKey) {
    assertThatThrownBy(() -> VapidKeys.of(publicKey, privateKey))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining(publicKey)
        .hasMessageNotContaining(privateKey);
  }

  @ParameterizedTest
  @CsvSource({"https://fcm.googleapis.com", "https://fcm.googleapis.com/"})
  @DisplayName("SC-NOTIF-013 endpoint sans chemin : aud inchangée")
  void noPath(String endpoint) {
    assertThat(VapidJwt.parse(fixed().authorization(endpoint)).claims())
        .contains("\"aud\":\"https://fcm.googleapis.com\"");
  }
}
