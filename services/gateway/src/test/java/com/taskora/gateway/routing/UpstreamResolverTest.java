package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.application.port.in.ResolveUpstreamUseCase;
import com.taskora.gateway.application.service.UpstreamResolver;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.ServiceAddresses;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SC-GW-009, SC-GW-019 — résolution : adresses de la configuration, état lu du fichier. */
class UpstreamResolverTest {

  private static ServiceAddresses addresses(String board) {
    Map<Family, String> values = new EnumMap<>(Family.class);
    values.put(Family.IDENTITY, "identity:8080");
    values.put(Family.BOARD, board);
    values.put(Family.ATTACHMENT, "attachment:8080");
    values.put(Family.NOTIFICATION, "notification:8080");
    values.put(Family.IMPORT, "import:8080");
    return ServiceAddresses.of(values);
  }

  @Test
  @DisplayName("SC-GW-019 — prête dès que le fichier d'amonts a été lu")
  void readyFollowsTheFileState() {
    AtomicBoolean loaded = new AtomicBoolean();
    ResolveUpstreamUseCase resolver = new UpstreamResolver(addresses("board:8080"), loaded::get);

    assertThat(resolver.ready()).isFalse();
    loaded.set(true);
    assertThat(resolver.ready()).isTrue();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({"board:1, true", "board:65535, true", "board:0, false", "board:65536, false"})
  @DisplayName("SC-GW-009 — port hors 1 à 65535 : aucun amont utilisable")
  void onlyAUsablePortGivesAnUpstream(String value, boolean usable) {
    ResolveUpstreamUseCase resolver = new UpstreamResolver(addresses(value), () -> true);

    assertThat(resolver.resolve(Family.BOARD).family()).isEqualTo(Family.BOARD);
    assertThat(resolver.resolve(Family.BOARD).hostPort()).isEqualTo(usable ? value : null);
    assertThat(resolver.resolve(Family.IDENTITY).hostPort()).isEqualTo("identity:8080");
    assertThat(resolver.resolve(Family.DEFAULT).hostPort()).isNull();
  }
}
