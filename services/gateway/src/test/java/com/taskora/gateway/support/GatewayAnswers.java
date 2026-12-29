package com.taskora.gateway.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Réponses que la gateway émet elle-même (contrat gateway.yaml 0.3.0-g2), vérifiées à l'octet : 404
 * d'une route sans service, santé publique, 503 avant la première lecture des amonts.
 */
public final class GatewayAnswers {
  public static final String NOT_FOUND = "{\"error\":\"Ressource introuvable.\"}";
  public static final String HEALTH = "{\"status\":\"ok\",\"app\":\"Taskora\"}";
  public static final String UNAVAILABLE = "{\"error\":\"Erreur interne du serveur.\"}";

  private GatewayAnswers() {}

  public static void assertNotFound(RawHttp.Response r, String method, String call) {
    assertOwnAnswer(r, method, call, 404, NOT_FOUND);
  }

  public static void assertHealthy(RawHttp.Response r, String method, String call) {
    assertOwnAnswer(r, method, call, 200, HEALTH);
  }

  private static void assertOwnAnswer(
      RawHttp.Response r, String method, String call, int status, String body) {
    byte[] expected = body.getBytes(StandardCharsets.UTF_8);
    assertThat(r.status()).as(call).isEqualTo(status);
    if ("HEAD".equals(method)) {
      assertThat(r.body()).as(call).isEmpty();
    } else {
      assertThat(r.body()).as(call).isEqualTo(expected);
    }
    assertThat(r.headers("Content-Type")).as(call).containsExactly("application/json");
    assertThat(r.headers("Cache-Control")).as(call).containsExactly("no-cache, private");
    assertThat(r.headers("X-Content-Type-Options")).as(call).containsExactly("nosniff");
    assertThat(r.headers("Content-Length"))
        .as(call)
        .containsExactly(String.valueOf(expected.length));
    for (String absent :
        new String[] {"Transfer-Encoding", "WWW-Authenticate", "Location", "X-Taskora-Backend"}) {
      assertThat(r.hasHeader(absent)).as(call + " sans " + absent).isFalse();
    }
  }

  /** HEAD lu jusqu'à la fermeture : rien ne suit la ligne vide des en-têtes. */
  public static void assertNoBodyAfterHead(int port, String target, String... headerLines) {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(30_000);
      socket.getOutputStream().write(RawHttp.head("HEAD", target, port, -1, headerLines));
      socket.getOutputStream().flush();
      String all = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
      assertThat(all).as("HEAD " + target).endsWith("\r\n\r\n");
      assertThat(all.indexOf("\r\n\r\n")).as("HEAD " + target).isEqualTo(all.length() - 4);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
