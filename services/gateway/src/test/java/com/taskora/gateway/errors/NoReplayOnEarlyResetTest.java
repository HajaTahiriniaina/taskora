package com.taskora.gateway.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-021 (G-ADR-13) — rejeu avant envoi : l'amont coupe (RST) dès l'accept, parfois avant que la
 * gateway ait écrit la requête. Reactor Netty rouvre alors une connexion et rejoue, sauf si le
 * rejeu est désactivé. C'est une course, d'où les appels nombreux et simultanés (rejeu réactivé, à
 * 16 appels simultanés : 930 à 1 030 connexions pour 600 POST sur 6 exécutions). Sens unique : sans
 * rejeu, il ne peut pas y avoir plus d'une connexion par requête.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NoReplayOnEarlyResetTest {
  private static final int REQUESTS = 600;
  private static final int CONCURRENCY = 16;

  private static final ResetOnAccept UPSTREAM = new ResetOnAccept();
  private static final GatewayFixture FIX = GatewayFixture.create(UPSTREAM.allServices(), "30s");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @AfterAll
  static void close() throws IOException {
    UPSTREAM.server.close();
  }

  @LocalServerPort int port;

  @Test
  @DisplayName(
      "SC-GW-021 / G-ADR-13 — amont qui coupe dès l'accept : une connexion par POST, jamais deux")
  void oneConnectionPerPostWhenResetOnAccept() throws Exception {
    String bearer = FIX.bearer("camille@exemple.fr");
    byte[] json = "{\"title\":\"x\"}".getBytes(StandardCharsets.UTF_8);
    List<Integer> statuses = new ArrayList<>();

    try (ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY)) {
      List<Future<Integer>> calls = new ArrayList<>();
      for (int i = 0; i < REQUESTS; i++) {
        calls.add(
            pool.submit(() -> RawHttp.send(port, "POST", "/api/boards", json, bearer).status()));
      }
      for (Future<Integer> call : calls) {
        statuses.add(call.get());
      }
    }

    assertThat(statuses).hasSize(REQUESTS).containsOnly(502);
    await()
        .during(Duration.ofSeconds(1))
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(UPSTREAM.accepted.get())
                .as("connexions reçues par l'amont pour %d POST", REQUESTS)
                .isEqualTo(REQUESTS));
  }

  /** Amont qui compte les connexions et les coupe brutalement sans rien lire. */
  private static final class ResetOnAccept {
    private final ServerSocket server;
    private final AtomicInteger accepted = new AtomicInteger();

    ResetOnAccept() {
      try {
        server = new ServerSocket(0, 200, InetAddress.getLoopbackAddress());
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
      Thread.ofPlatform().daemon().name("reset-on-accept").start(this::acceptLoop);
    }

    Map<String, String> allServices() {
      Map<String, String> m = new LinkedHashMap<>();
      GatewayFixture.SERVICES.forEach(k -> m.put(k, "127.0.0.1:" + server.getLocalPort()));
      return m;
    }

    private void acceptLoop() {
      while (!server.isClosed()) {
        try (Socket socket = server.accept()) {
          accepted.incrementAndGet();
          socket.setSoLinger(true, 0);
        } catch (IOException e) {
          // socket d'écoute fermé, ou connexion déjà perdue
        }
      }
    }
  }
}
