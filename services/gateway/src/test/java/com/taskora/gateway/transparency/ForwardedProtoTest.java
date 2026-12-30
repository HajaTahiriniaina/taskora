package com.taskora.gateway.transparency;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-002 (G-ADR-5) — derrière nginx, qui envoie déjà {@code X-Forwarded-Proto}, la gateway
 * n'ajoute pas sa propre valeur : l'amont reçoit celle de nginx, seule.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ForwardedProtoTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"https", "http"})
  @DisplayName("SC-GW-002 — X-Forwarded-Proto reçu : une seule valeur, inchangée")
  void receivedProtoIsNotDuplicated(String proto) {
    FIX.resetAll();

    RawHttp.send(
        port,
        "GET",
        "/api/notifications",
        FIX.bearer("camille@exemple.fr"),
        "X-Forwarded-Proto: " + proto);

    assertThat(FIX.totalHits()).isEqualTo(1);
    List<LoggedRequest> seen =
        GatewayFixture.SERVICES.stream()
            .flatMap(k -> FIX.server(k).findAll(anyRequestedFor(anyUrl())).stream())
            .toList();
    assertThat(seen.getFirst().getHeaders().getHeader("X-Forwarded-Proto").values())
        .containsExactly(proto);
  }
}
