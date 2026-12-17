package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.notification.domain.exception.ResourceNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-NOTIF-022 (EN4, N-DV-10) — l'identifiant de chemin admis est {@code [1-9][0-9]{0,9}} et au
 * plus 2 147 483 647 ; toute autre forme est refusée par {@link ResourceNotFoundException} («
 * Ressource introuvable. »). Rouge tant que {@link PathIdConverter} n'est pas écrit.
 */
class PathIdConverterTest {

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "1,1",
    "6,6",
    "10,10",
    "90001,90001",
    "2147483646,2147483646",
    "2147483647,2147483647"
  })
  @DisplayName("SC-NOTIF-022 forme canonique dans la borne 32 bits : acceptée")
  void accepted(String segment, int expected) {
    assertThat(PathIdConverter.parse(segment)).isEqualTo(expected);
  }

  @ParameterizedTest(name = "« {0} »")
  @ValueSource(
      strings = {
        "",
        "abc",
        "0",
        "00",
        "-1",
        "+6",
        "06",
        " 6",
        "6 ",
        "6\n",
        "6\u0000",
        "1.5",
        "1e3",
        "0x10",
        "2147483648",
        "4294967296",
        "99999999999",
        "12345678901234567890",
        "١٢٣",
        "１２",
        "read-all",
        "unread-count"
      })
  @DisplayName(
      "SC-NOTIF-022 abc, 0, -1, 06, ' 6', hors 32 bits, chiffres non ASCII, saut de ligne final :"
          + " refusés (404 « Ressource introuvable. »)")
  void refused(String segment) {
    assertThatThrownBy(() -> PathIdConverter.parse(segment))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("Ressource introuvable.");
  }
}
