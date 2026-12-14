package com.taskora.notification.adapter.out.push;

import static com.taskora.notification.support.EcKeys.unb64;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.notification.support.Browser;
import com.taskora.notification.support.EcKeys;
import com.taskora.notification.support.WebPushDecryptor;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-NOTIF-013 — vecteurs de la RFC 8291 (§5 et annexe A, clés publiques de l'exemple). */
class Rfc8291VectorTest {
  private static final String PLAINTEXT = "When I grow up, I want to be a watermelon";
  private static final String AS_PUBLIC =
      "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
  private static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
  private static final String UA_PUBLIC =
      "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
  private static final String UA_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94";
  private static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
  private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
  private static final String HEADER =
      "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmY"
          + "WAmS6TlzAC8wEqKK6PBru3jl7A8";
  private static final String CIPHERTEXT =
      "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ";

  private static byte[] expectedBody() {
    byte[] header = unb64(HEADER);
    byte[] cipher = unb64(CIPHERTEXT);
    byte[] out = Arrays.copyOf(header, header.length + cipher.length);
    System.arraycopy(cipher, 0, out, header.length, cipher.length);
    return out;
  }

  @Test
  @DisplayName("SC-NOTIF-013 le déchiffreur indépendant des tests lit le vecteur de la RFC 8291")
  void independentDecryptorMatchesRfc() {
    WebPushDecryptor.Decrypted d =
        WebPushDecryptor.decrypt(
            expectedBody(), EcKeys.privateKey(unb64(UA_PRIVATE)), unb64(UA_PUBLIC), unb64(AUTH));
    assertThat(new String(d.payload(), StandardCharsets.UTF_8)).isEqualTo(PLAINTEXT);
  }

  @Test
  @DisplayName("SC-NOTIF-013 vecteur de la RFC 8291 reproduit octet pour octet")
  void rfcVector() {
    byte[] text = PLAINTEXT.getBytes(StandardCharsets.UTF_8);
    byte[] record = Arrays.copyOf(text, text.length + 1);
    record[text.length] = 2;
    KeyPair sender =
        new KeyPair(EcKeys.publicKey(unb64(AS_PUBLIC)), EcKeys.privateKey(unb64(AS_PRIVATE)));
    byte[] body =
        new Aes128GcmEncryptor(new SecureRandom())
            .encryptRecord(record, unb64(UA_PUBLIC), unb64(AUTH), unb64(SALT), sender);
    assertThat(body).isEqualTo(expectedBody());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-013 encrypt : rs 4096, clé de 65 octets, remplissage à 2 820, sel et clé"
          + " éphémère neufs à chaque message")
  void encrypt() {
    Aes128GcmEncryptor encryptor = new Aes128GcmEncryptor(new SecureRandom());
    Browser browser = Browser.create();
    byte[] payload = "{\"title\":\"é\"}".getBytes(StandardCharsets.UTF_8);
    WebPushDecryptor.Decrypted a =
        browser.decrypt(encryptor.encrypt(payload, browser.p256dh(), browser.auth()));
    WebPushDecryptor.Decrypted b =
        browser.decrypt(encryptor.encrypt(payload, browser.p256dh(), browser.auth()));
    assertThat(a.payload()).isEqualTo(payload);
    assertThat(a.record()).hasSize(2820);
    assertThat(a.recordSize()).isEqualTo(4096);
    assertThat(a.senderPublic()).hasSize(65);
    assertThat(a.salt()).isNotEqualTo(b.salt());
    assertThat(a.senderPublic()).isNotEqualTo(b.senderPublic());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "AAAA",
        "",
        "!!!!",
        // point hors de la courbe : 0x04 suivi de 64 octets à 1
        "BAEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE"
      })
  @DisplayName("SC-NOTIF-013 p256dh indécodable ou hors courbe : IllegalArgumentException")
  void invalidKey(String p256dh) {
    Aes128GcmEncryptor encryptor = new Aes128GcmEncryptor(new SecureRandom());
    assertThatThrownBy(() -> encryptor.encrypt(new byte[1], p256dh, Browser.create().auth()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("SC-NOTIF-013 charge de plus de 4 078 octets refusée")
  void tooLarge() {
    Browser browser = Browser.create();
    Aes128GcmEncryptor encryptor = new Aes128GcmEncryptor(new SecureRandom());
    assertThatThrownBy(() -> encryptor.encrypt(new byte[4079], browser.p256dh(), browser.auth()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-013 chiffrement d'une charge de 4 Ko rapide au p95 (exigence indicative de 5 ms,"
          + " borne de test élargie à 25 ms)")
  void performance() {
    Aes128GcmEncryptor encryptor = new Aes128GcmEncryptor(new SecureRandom());
    Browser browser = Browser.create();
    byte[] payload = new byte[4000];
    long[] nanos = new long[200];
    for (int i = -100; i < nanos.length; i++) {
      long start = System.nanoTime();
      encryptor.encrypt(payload, browser.p256dh(), browser.auth());
      if (i >= 0) {
        nanos[i] = System.nanoTime() - start;
      }
    }
    Arrays.sort(nanos);
    assertThat(nanos[189]).as("p95 en nanosecondes").isLessThan(25_000_000L);
  }
}
