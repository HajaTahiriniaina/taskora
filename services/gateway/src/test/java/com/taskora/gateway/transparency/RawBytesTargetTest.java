package com.taskora.gateway.transparency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-002 (G-ADR-5) — les octets non ASCII écrits bruts dans la cible arrivent inchangés à
 * l'amont, comme derrière nginx seul.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RawBytesTargetTest {
  private static final RawUpstream UPSTREAM = new RawUpstream(RawBytesTargetTest::ok);
  private static final GatewayFixture FIX = GatewayFixture.create(allServicesTo(UPSTREAM));

  private static Map<String, String> allServicesTo(RawUpstream upstream) {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, upstream.hostPort()));
    return m;
  }

  private static void ok(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    RawUpstream.respond(out, 200, "OK", List.of(), "ok".getBytes(StandardCharsets.UTF_8));
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @AfterAll
  static void closeUpstream() {
    UPSTREAM.close();
  }

  @LocalServerPort int port;

  @BeforeEach
  void clear() {
    UPSTREAM.clear();
  }

  /** Un caractère par octet : {@link RawHttp} et {@link RawUpstream} parlent ISO-8859-1. */
  private static String wire(String target) {
    return new String(target.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
  }

  private void assertRelayedByteForByte(String sent) {
    RawHttp.Response r = RawHttp.send(port, "GET", sent, FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isEqualTo(200);
    assertThat(UPSTREAM.requests()).extracting(RawUpstream.Request::target).containsExactly(sent);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/api/boards?q=é",
        "/api/boards?q=€&r=😀",
        "/api/boards?q=é%C3%A9%zz",
        "/api/boards/é",
        "/api/boards/été€/cards?x=1",
        "/api/boards/{é}|"
      })
  @DisplayName("SC-GW-002 — octets UTF-8 bruts de la requête et du chemin relayés à l'identique")
  void rawUtf8IsRelayedUnchanged(String target) {
    assertRelayedByteForByte(wire(target));
  }

  /** « é » en Latin-1 (octet 0xE9 seul) : pas de l'UTF-8, nginx le relaie quand même. */
  @ParameterizedTest(name = "[{index}]")
  @ValueSource(strings = {"/api/boards?q=é", "/api/boards/é"})
  @DisplayName("SC-GW-002 — octet isolé hors UTF-8 (0xE9) relayé à l'identique")
  void rawNonUtf8ByteIsRelayedUnchanged(String target) {
    assertRelayedByteForByte(target);
  }
}
