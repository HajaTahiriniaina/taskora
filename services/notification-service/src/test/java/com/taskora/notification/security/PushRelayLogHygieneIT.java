package com.taskora.notification.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.T3TestBase;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-NOTIF-017 — relais : ni message, ni endpoint, ni clé dans les journaux et last_error. */
@ExtendWith(OutputCaptureExtension.class)
class PushRelayLogHygieneIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of("logging.level.com.taskora", () -> "DEBUG"));
  }

  @Test
  @DisplayName("SC-NOTIF-017 succès, expiré, refus, panne : aucune valeur sentinelle")
  void noLeak(CapturedOutput output) {
    String path = Sentinels.ENDPOINT_PATH;
    int id = 9801;
    for (String status : List.of("201", "410", "403", "503")) {
      device(id++, BOB, fcm(path + "-" + status));
      PushServiceSimulator.SERVER.stubFor(
          post(urlPathMatching(".*-" + status))
              .willReturn(
                  aResponse().withStatus(Integer.parseInt(status)).withBody(Sentinels.MESSAGE)));
    }
    Instant now = Instant.now();
    delivery(
        BOB,
        null,
        "{\"body\":\"" + Sentinels.MESSAGE + "\"}",
        "PENDING",
        0,
        now.minusSeconds(1),
        now,
        now.plusSeconds(3_600));

    context.getBean(DeliverPendingPushUseCase.class).deliverDue();

    assertThat(pushRequests()).hasSize(4);
    assertThat(output.getAll())
        .doesNotContain(path)
        .doesNotContain(Sentinels.MESSAGE)
        .doesNotContain(BROWSER.p256dh())
        .doesNotContain(BROWSER.auth())
        .doesNotContain("vapid t=");
    assertThat(deliveries())
        .extracting(d -> String.valueOf(d.get("last_error")))
        .allSatisfy(e -> assertThat(e).doesNotContain(path).doesNotContain(Sentinels.MESSAGE));
  }
}
