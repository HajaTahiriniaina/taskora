package com.taskora.notification.domain.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SC-NOTIF-013 — remplissage identique à {@code minishlink/web-push} (N-ADR-4). */
class PaddingRuleTest {

  @ParameterizedTest(name = "charge de {0} octets → {1}")
  @CsvSource({"0, 2820", "1, 2820", "2818, 2820", "2819, 2820", "2820, 2821", "4078, 4079"})
  @DisplayName("SC-NOTIF-013 charge, 0x02, puis zéros jusqu'à 2 820 octets")
  void record(int payloadLength, int recordLength) {
    byte[] payload = new byte[payloadLength];
    Arrays.fill(payload, (byte) 'a');
    byte[] record = PaddingRule.record(payload);
    assertThat(record).hasSize(recordLength);
    assertThat(Arrays.copyOf(record, payloadLength)).isEqualTo(payload);
    assertThat(record[payloadLength]).isEqualTo((byte) 2);
    for (int i = payloadLength + 1; i < record.length; i++) {
      assertThat(record[i]).isZero();
    }
  }

  @Test
  @DisplayName("SC-NOTIF-013 charge de 4 079 octets refusée")
  void tooLarge() {
    assertThatThrownBy(() -> PaddingRule.record(new byte[4079]))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @CsvSource({"VERY_LOW, very-low", "LOW, low", "NORMAL, normal", "HIGH, high"})
  @DisplayName("SC-NOTIF-013 en-tête Urgency")
  void urgency(Urgency urgency, String header) {
    assertThat(urgency.headerValue()).isEqualTo(header);
  }
}
