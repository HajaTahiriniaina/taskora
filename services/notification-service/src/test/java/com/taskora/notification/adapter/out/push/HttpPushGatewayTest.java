package com.taskora.notification.adapter.out.push;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.domain.push.PushResult;
import com.taskora.notification.domain.push.PushTarget;
import com.taskora.notification.domain.push.Urgency;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Adaptateur sans clés VAPID (N-ADR-10 point 2), sans contexte Spring ni réseau. */
@ExtendWith(OutputCaptureExtension.class)
class HttpPushGatewayTest {
  /** Note tout appel : aucun n'est attendu. */
  private static final class RecordingResolver implements DnsResolver {
    private final List<String> hosts = new CopyOnWriteArrayList<>();

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
      hosts.add(host);
      throw new UnknownHostException("aucune résolution attendue");
    }

    @Override
    public String resolveCanonicalHostname(String host) {
      hosts.add(host);
      return host;
    }
  }

  private final RecordingResolver resolver = new RecordingResolver();

  private PushResult sendWithoutVapid(String endpoint) throws NoSuchAlgorithmException {
    try (HttpPushGateway gateway =
        new HttpPushGateway(
            resolver,
            SSLContext.getDefault(),
            Clock.systemUTC(),
            new Aes128GcmEncryptor(new SecureRandom()),
            null)) {
      return gateway.send(
          new PushTarget(21, endpoint, "p256dh-de-test", "auth-de-test"),
          "{}".getBytes(StandardCharsets.UTF_8),
          Duration.ofSeconds(60),
          Urgency.NORMAL);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://fcm.googleapis.com/sentinelle", "https://evil.test/sentinelle"})
  @DisplayName(
      "SC-NOTIF-014 sans clés VAPID : NOT_CONFIGURED, avant la liste blanche, aucune résolution")
  void notConfigured(String endpoint) throws NoSuchAlgorithmException {
    assertThat(sendWithoutVapid(endpoint))
        .isEqualTo(new PushResult.Failure(PushResult.FailureKind.NOT_CONFIGURED));
    assertThat(resolver.hosts).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://fcm.googleapis.com/sentinelle", "https://evil.test/sentinelle"})
  @DisplayName("SC-NOTIF-017 sans clés VAPID : un seul WARN, avec l'id seul")
  void logWithoutEndpoint(String endpoint, CapturedOutput output) throws NoSuchAlgorithmException {
    sendWithoutVapid(endpoint);
    assertThat(output.getAll().lines().filter(l -> l.contains("WARN")))
        .singleElement()
        .asString()
        .endsWith("push en échec kind=NOT_CONFIGURED subscription=21")
        .doesNotContain("/sentinelle", "host=");
  }
}
