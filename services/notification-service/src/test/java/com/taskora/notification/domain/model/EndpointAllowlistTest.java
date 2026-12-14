package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-NOTIF-012 — corpus de SC-PUSH-002 et services connus. */
class EndpointAllowlistTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://fcm.googleapis.com/fcm/send/x",
        "https://fcm.googleapis.com:8443/fcm/send/x",
        "https://user@fcm.googleapis.com/fcm/send/x",
        "https://169.254.169.254/latest/meta-data",
        "https://evil.com/fcm.googleapis.com",
        "https://fcm.googleapis.com.evil.com/x",
        "https://[::1]/x",
        "https://127.0.0.1/x",
        "https://fcm.googleapis.com\n/x",
        "https://fcm.googleapis.com/x\n",
        ""
      })
  @DisplayName("SC-NOTIF-012 corpus anti-SSRF refusé")
  void refused(String endpoint) {
    assertThat(EndpointAllowlist.isAllowed(endpoint)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://fcm.googleapis.com/fcm/send/abc:APA91b",
        "https://android.googleapis.com/gcm/send/x",
        "https://updates.push.services.mozilla.com/wpush/v2/gAAAA",
        "https://push.services.mozilla.com/x",
        "https://web.push.apple.com/QGx",
        "https://wns2-par02p.notify.windows.com/w/?token=BQYAAAD%2bx"
      })
  @DisplayName("SC-NOTIF-012 les services des navigateurs sont acceptés")
  void accepted(String endpoint) {
    assertThat(EndpointAllowlist.isAllowed(endpoint)).isTrue();
  }

  @ParameterizedTest(name = "{0} octets")
  @ValueSource(ints = {1999, 2000, 2001, 5000})
  @DisplayName("SC-NOTIF-012 borne de 2 000 octets")
  void lengthBound(int length) {
    String base = "https://fcm.googleapis.com/";
    String endpoint = base + "a".repeat(length - base.length());
    assertThat(EndpointAllowlist.isAllowed(endpoint)).isEqualTo(length <= 2000);
  }
}
