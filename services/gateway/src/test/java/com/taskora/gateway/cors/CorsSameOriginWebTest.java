package com.taskora.gateway.cors;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.taskora.gateway.cors.CorsAssertions.assertNoCors;
import static com.taskora.gateway.cors.CorsAssertions.assertSame;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.gateway.support.RawHttp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SC-MOB-004 : le web en même origine (nginx transmet {@code Host} sans le port). */
class CorsSameOriginWebTest extends AbstractCorsTest {
  private static final String ORIGIN = "Origin: http://localhost:8080";
  private static final String HOST = "Host: localhost";

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
    "POST, /api/boards, BOARD",
    "PATCH, /api/cards/1, BOARD",
    "DELETE, /api/comments/1, BOARD",
    "PUT, /api/notifications, NOTIFICATION",
    "POST, /api/auth/login, IDENTITY"
  })
  @DisplayName("SC-MOB-004 écriture du web : relayée avec Origin et corps, réponse inchangée")
  void writesAreUnchanged(String method, String path, String service) {
    byte[] body = bytes("{\"email\":\"web@example.test\",\"title\":\"essai\"}");
    String type = "Content-Type: application/json";
    RawHttp.Response reference = RawHttp.send(port, method, path, body, HOST, auth(), type);
    FIX.server(service).resetRequests();

    RawHttp.Response r = RawHttp.send(port, method, path, body, HOST, ORIGIN, auth(), type);

    assertThat(r.status()).isEqualTo(200);
    assertSame(r, reference);
    assertNoCors(r);
    List<LoggedRequest> received =
        FIX.server(service).findAll(anyRequestedFor(urlPathEqualTo(path)));
    assertThat(received).hasSize(1);
    assertThat(received.getFirst().getMethod().getName()).isEqualTo(method);
    assertThat(received.getFirst().header("Origin").values())
        .containsExactly("http://localhost:8080");
    assertThat(received.getFirst().getBody()).isEqualTo(body);
  }
}
