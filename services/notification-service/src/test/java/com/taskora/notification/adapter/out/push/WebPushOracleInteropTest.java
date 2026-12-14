package com.taskora.notification.adapter.out.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.notification.support.EcKeys;
import com.taskora.notification.support.PhpOracle;
import com.taskora.notification.support.VapidJwt;
import com.taskora.notification.support.WebPushDecryptor;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-013 — interopérabilité avec {@code minishlink/web-push} v11 (oracle O6). Toutes les clés
 * de {@code t0-webpush.json} sont générées dans le conteneur de l'oracle, sans usage.
 */
class WebPushOracleInteropTest {

  static Stream<Arguments> sent() {
    return PhpOracle.results("t0-webpush.json").stream()
        .filter(r -> !PhpOracle.threw(r))
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  static Stream<Arguments> refused() {
    return PhpOracle.results("t0-webpush.json").stream()
        .filter(PhpOracle::threw)
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  private static byte[] std(JsonNode node) {
    return Base64.getDecoder().decode(node.asString());
  }

  private static JsonNode keys() {
    return PhpOracle.document("t0-webpush.json").get("keys");
  }

  private static WebPushDecryptor.Decrypted decrypt(byte[] body) {
    JsonNode k = keys();
    return WebPushDecryptor.decrypt(
        body,
        EcKeys.privateKey(EcKeys.unb64(k.get("syntheticBrowserPrivateKey").asString())),
        EcKeys.unb64(k.get("syntheticBrowserPublicKey").asString()),
        EcKeys.unb64(k.get("syntheticBrowserAuth").asString()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("sent")
  @DisplayName(
      "SC-NOTIF-013 même texte clair, même remplissage et même taille que web-push après"
          + " déchiffrement")
  void sameRecordAsPhp(String id, JsonNode result) {
    JsonNode value = result.get("value");
    byte[] payload = std(result.get("in").get("payload"));
    WebPushDecryptor.Decrypted php = decrypt(std(value.get("body")));
    assertThat(php.payload()).isEqualTo(payload);
    assertThat(php.record()).isEqualTo(std(value.get("record")));

    byte[] body =
        new Aes128GcmEncryptor(new SecureRandom())
            .encrypt(
                payload,
                keys().get("syntheticBrowserPublicKey").asString(),
                keys().get("syntheticBrowserAuth").asString());
    WebPushDecryptor.Decrypted java = decrypt(body);
    assertThat(java.record()).isEqualTo(php.record());
    assertThat(java.recordSize()).isEqualTo(php.recordSize());
    assertThat(java.senderPublic()).hasSameSizeAs(php.senderPublic());
    assertThat(body).hasSameSizeAs(std(value.get("body")));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("sent")
  @DisplayName("SC-NOTIF-013 même en-tête et mêmes revendications JWT que web-push, à l'octet près")
  void sameJwtAsPhp(String id, JsonNode result) {
    JsonNode value = result.get("value");
    VapidJwt php = VapidJwt.parse(value.get("headers").get("Authorization").asString());
    String publicKey = keys().get("syntheticVapidPublicKey").asString();
    assertThat(php.verifies(publicKey)).isTrue();
    long exp = PhpOracle.JSON.readTree(php.claims()).get("exp").asLong();
    String subject = result.get("in").get("subject").asString();
    VapidJwtSigner signer =
        new VapidJwtSigner(
            VapidKeys.of(publicKey, keys().get("syntheticVapidPrivateKey").asString()),
            subject.isEmpty() ? "mailto:admin@example.com" : subject,
            Clock.fixed(Instant.ofEpochSecond(exp - 43_200), ZoneOffset.UTC));
    VapidJwt java =
        VapidJwt.parse(signer.authorization(result.get("in").get("endpoint").asString()));
    assertThat(java.headerSegment()).isEqualTo(php.headerSegment());
    assertThat(java.claims()).isEqualTo(php.claims());
    assertThat(java.claimsSegment()).isEqualTo(php.claimsSegment());
    assertThat(java.k()).isEqualTo(php.k());
    assertThat(java.verifies(publicKey)).isTrue();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refused")
  @DisplayName("SC-NOTIF-013 ce que web-push refuse (taille, clé) est refusé aussi")
  void refusedAsPhp(String id, JsonNode result) {
    JsonNode in = result.get("in");
    assertThatThrownBy(() ->
            new Aes128GcmEncryptor(new SecureRandom())
                .encrypt(
                    std(in.get("payload")), in.get("p256dh").asString(), in.get("auth").asString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("SC-NOTIF-013 le jeu W couvre au moins 15 cas, dont des refus")
  void corpus() {
    assertThat(PhpOracle.results("t0-webpush.json")).hasSizeGreaterThanOrEqualTo(15);
    assertThat(sent().count()).isGreaterThanOrEqualTo(12);
    assertThat(refused().count()).isPositive();
  }
}
