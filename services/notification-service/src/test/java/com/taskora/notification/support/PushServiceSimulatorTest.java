package com.taskora.notification.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.notification.adapter.out.push.Aes128GcmEncryptor;
import com.taskora.notification.adapter.out.push.HttpPushGateway;
import com.taskora.notification.adapter.out.push.VapidJwtSigner;
import com.taskora.notification.adapter.out.push.VapidKeys;
import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-NOTIF-014 — le service push simulé accepte tout corps chiffré, comme un vrai. Un corps {@code
 * aes128gcm} commence par un sel aléatoire : une fois sur 65 536 ses deux premiers octets sont ceux
 * d'un fichier gzip ({@code 1f 8b}), que WireMock décompresse sans regarder {@code
 * Content-Encoding}.
 */
class PushServiceSimulatorTest {
  private static final int SALT_LENGTH = 16;

  /** Aléa réel, sauf le début du sel. */
  private static final class SaltPrefix extends SecureRandom {
    private static final long serialVersionUID = 1L;
    private final byte[] prefix;

    SaltPrefix(byte[] prefix) {
      this.prefix = prefix.clone();
    }

    @Override
    public void nextBytes(byte[] bytes) {
      super.nextBytes(bytes);
      if (bytes.length == SALT_LENGTH) {
        System.arraycopy(prefix, 0, bytes, 0, prefix.length);
      }
    }
  }

  @BeforeEach
  @AfterEach
  void reset() {
    PushServiceSimulator.SERVER.resetAll();
  }

  @ParameterizedTest(name = "sel commençant par {0}")
  @ValueSource(strings = {"1f8b", "1f8b08", "1f8b0800000000000000", "1f8c", "0000"})
  @DisplayName("SC-NOTIF-014 sel quelconque : 201, une requête au journal, corps exact")
  void anySalt(String hex) {
    byte[] prefix = HexFormat.of().parseHex(hex);
    Browser browser = Browser.create();
    PushServiceSimulator.SERVER.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(201)));
    PushServiceSimulator.Beans beans = new PushServiceSimulator.Beans();
    VapidJwtSigner signer =
        new VapidJwtSigner(
            VapidKeys.of(Sentinels.VAPID.publicKey(), Sentinels.VAPID.privateKey()),
            Sentinels.SUBJECT,
            Clock.systemUTC());

    PushResult result;
    try (HttpPushGateway gateway =
        new HttpPushGateway(
            new PushServiceSimulator.Resolver(),
            beans.testPushSslContext(),
            Clock.systemUTC(),
            new Aes128GcmEncryptor(new SaltPrefix(prefix)),
            signer)) {
      result =
          gateway.send(
              new PushTarget(
                  1,
                  "https://" + PushServiceSimulator.FCM + "/fcm/send/sel",
                  browser.p256dh(),
                  browser.auth()),
              "{\"n\":1}".getBytes(StandardCharsets.UTF_8),
              Duration.ofSeconds(60),
              Urgency.NORMAL);
    }

    assertThat(result).isEqualTo(new PushResult.Delivered());
    List<LoggedRequest> requests = PushServiceSimulator.SERVER.findAll(postRequestedFor(anyUrl()));
    assertThat(requests).hasSize(1);
    byte[] body = requests.getFirst().getBody();
    assertThat(Arrays.copyOf(body, prefix.length)).isEqualTo(prefix);
    assertThat(new String(browser.decrypt(body).payload(), StandardCharsets.UTF_8))
        .isEqualTo("{\"n\":1}");
  }
}
