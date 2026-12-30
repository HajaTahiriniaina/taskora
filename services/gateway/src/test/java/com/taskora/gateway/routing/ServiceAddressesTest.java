package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.ServiceAddresses;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-GW-001 — cinq adresses fixes, une par service, contrôlées à la construction. */
class ServiceAddressesTest {

  private static Map<Family, String> valid() {
    Map<Family, String> values = new EnumMap<>(Family.class);
    values.put(Family.IDENTITY, "identity:8080");
    values.put(Family.BOARD, "board:8080");
    values.put(Family.ATTACHMENT, "attachment:8080");
    values.put(Family.NOTIFICATION, "notification:8080");
    values.put(Family.IMPORT, "import:8080");
    return values;
  }

  @Test
  @DisplayName("SC-GW-001 — six familles : les cinq services et DEFAULT, qui n'a pas d'adresse")
  void eachServiceHasItsAddressAndDefaultHasNone() {
    ServiceAddresses addresses = ServiceAddresses.of(valid());

    assertThat(Family.values())
        .containsExactlyInAnyOrder(
            Family.IDENTITY,
            Family.BOARD,
            Family.ATTACHMENT,
            Family.NOTIFICATION,
            Family.IMPORT,
            Family.DEFAULT);
    valid().forEach((family, value) -> assertThat(addresses.hostPort(family)).isEqualTo(value));
    assertThat(addresses.hostPort(Family.DEFAULT)).isNull();
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = Family.class, mode = EnumSource.Mode.EXCLUDE, names = "DEFAULT")
  @DisplayName("SC-GW-001 — un service manquant : refus qui le nomme")
  void aMissingServiceIsNamed(Family family) {
    Map<Family, String> values = valid();
    values.remove(family);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> ServiceAddresses.of(values))
        .satisfies(e -> assertThat(e.getMessage()).containsIgnoringCase(family.name()));
  }

  @Test
  @DisplayName("SC-GW-001 — une adresse pour DEFAULT : refus")
  void defaultIsNotAService() {
    Map<Family, String> values = valid();
    values.put(Family.DEFAULT, "api:8080");

    assertThatIllegalArgumentException().isThrownBy(() -> ServiceAddresses.of(values));
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(
      strings = {
        "Marqueur4242:8080",
        "marqueur4242",
        "marqueur4242:",
        ":4242",
        "http://marqueur4242:8080",
        "marqueur_4242:8080",
        "marqueur4242:123456",
        "marqueur4242:8080 ",
        "marqueur4242:8080\n",
        ""
      })
  @DisplayName("SC-GW-001 — valeur hors format : refus qui nomme le service, jamais la valeur")
  void anInvalidValueNamesTheServiceOnly(String value) {
    Map<Family, String> values = valid();
    values.put(Family.NOTIFICATION, value);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> ServiceAddresses.of(values))
        .satisfies(e -> {
          assertThat(e.getMessage()).containsIgnoringCase("notification");
          if (!value.isEmpty()) {
            assertThat(e.getMessage()).doesNotContain(value.strip()).doesNotContain("4242");
          }
        });
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"127.0.0.1:0", "127.0.0.1:99999", "board-bis.local:65535", "api:80"})
  @DisplayName("SC-GW-009 — seul le format compte : un port hors plage est accepté ici")
  void onlyTheFormatIsChecked(String value) {
    Map<Family, String> values = valid();
    values.put(Family.BOARD, value);

    assertThat(ServiceAddresses.of(values).hostPort(Family.BOARD)).isEqualTo(value);
  }
}
