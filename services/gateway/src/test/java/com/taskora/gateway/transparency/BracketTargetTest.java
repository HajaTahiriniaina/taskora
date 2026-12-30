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
 * SC-GW-014, SC-GW-029 (revue B1) — {@code [} et {@code ]} arrivent à l'amont octet pour octet,
 * dans le chemin comme dans la requête ; le refus de l'amont revient avec son corps et son {@code
 * Content-Type}, y compris un 400 suivi d'une fermeture de connexion comme le fait Tomcat.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BracketTargetTest {
  private static final String PAGE = "<!doctype html><title>HTTP Status 400 – Bad Request</title>";
  private static final String TYPE = "text/html;charset=utf-8";

  private static volatile boolean refuse;
  private static final RawUpstream UPSTREAM = new RawUpstream(BracketTargetTest::answer);
  private static final GatewayFixture FIX = GatewayFixture.create(allServicesTo(UPSTREAM));

  private static Map<String, String> allServicesTo(RawUpstream upstream) {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, upstream.hostPort()));
    return m;
  }

  private static void answer(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    if (!refuse) {
      RawUpstream.respond(
          out, 200, "OK", java.util.List.of(), "ok".getBytes(StandardCharsets.UTF_8));
      return;
    }
    byte[] page = PAGE.getBytes(StandardCharsets.UTF_8);
    // Comme Tomcat : phrase de raison vide, Connection: close, puis fermeture.
    out.write(
        ("HTTP/1.1 400 \r\nContent-Type: "
                + TYPE
                + "\r\nContent-Language: en\r\nContent-Length: "
                + page.length
                + "\r\nConnection: close\r\n\r\n")
            .getBytes(StandardCharsets.ISO_8859_1));
    out.write(page);
    out.flush();
    throw new IOException("fermeture après le refus");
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
    refuse = false;
  }

  private RawHttp.Response get(String target) {
    String sent = new String(target.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
    RawHttp.Response r = RawHttp.send(port, "GET", sent, FIX.bearer("camille@exemple.fr"));
    assertThat(UPSTREAM.requests())
        .as("cible reçue par l'amont (réponse au client : %s)", r.status())
        .extracting(RawUpstream.Request::target)
        .containsExactly(sent);
    return r;
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/api/cards/[1]",
        "/api/cards/[1",
        "/api/cards/1]",
        "/api/boards/a[b]/cards?labels[]=1&q=%5B",
        "/api/cards/%5B[1]%5D/comments",
        "/api/cards/{[é]}|",
        // Témoins : formes déjà relayées.
        "/api/cards/%5B1%5D",
        "/api/boards/1/cards?labels[]=1"
      })
  @DisplayName("SC-GW-014 SC-GW-029 — crochets relayés à l'amont octet pour octet")
  void bracketsAreRelayedByteForByte(String target) {
    RawHttp.Response r = get(target);

    assertThat(r.status()).isEqualTo(200);
    assertThat(r.bodyText()).isEqualTo("ok");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/api/cards/[1]",
        // Témoins : le 400 suivi d'une fermeture est déjà rendu entier pour ces cibles.
        "/api/boards/1%2Fcards",
        "/api/boards/1/cards?labels[]=1"
      })
  @DisplayName(
      "SC-GW-014 SC-GW-029 — 400 de l'amont puis fermeture : statut, Content-Type et corps rendus")
  void upstreamRefusalIsReturnedWhole(String target) {
    refuse = true;

    RawHttp.Response r = get(target);

    assertThat(r.status()).isEqualTo(400);
    assertThat(r.headers("Content-Type")).containsExactly(TYPE);
    assertThat(r.bodyText()).isEqualTo(PAGE);
  }
}
