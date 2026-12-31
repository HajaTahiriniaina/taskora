package com.taskora.gateway.cors;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LoginProbe;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Contexte commun aux tests CORS : limite de connexion active, import sur un port fermé (502), les
 * autres services sur WireMock, délai de réponse de 1 s (504).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "gateway.login-limit.enabled=true")
abstract class AbstractCorsTest {
  static final GatewayFixture FIX = GatewayFixture.create(Map.of("IMPORT", closedAddress()));

  private static String closedAddress() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return "127.0.0.1:" + socket.getLocalPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    LoginProbe.writeSwitch(FIX, "on");
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  static String auth() {
    return FIX.bearer("camille@exemple.fr");
  }

  static void stub(String service, String path, ResponseDefinitionBuilder response) {
    FIX.server(service).stubFor(any(urlPathEqualTo(path)).atPriority(1).willReturn(response));
  }

  static ResponseDefinitionBuilder answer(int status) {
    return aResponse().withStatus(status);
  }

  /** Épuise la limite de connexion de cet e-mail et rend le refus obtenu. */
  RawHttp.Response tooManyLogins(String email, String... headerLines) {
    LoginProbe.identityAnswers(FIX, 401);
    byte[] body = LoginProbe.credentials(email);
    for (int i = 0; i < 10; i++) {
      LoginProbe.login(port, body);
    }
    return LoginProbe.login(port, body, headerLines);
  }

  /** POST au corps {@code chunked} invalide dès le premier bloc (voir SC-GW-016). */
  RawHttp.Response malformedPost(String... headerLines) {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      List<String> lines = new ArrayList<>(List.of(headerLines));
      lines.add(auth());
      lines.add("Transfer-Encoding: chunked");
      socket
          .getOutputStream()
          .write(RawHttp.head("POST", "/api/boards", port, -1, lines.toArray(String[]::new)));
      socket.getOutputStream().write(bytes("zz\r\nhello\r\n0\r\n\r\n"));
      socket.getOutputStream().flush();
      return RawHttp.read(socket.getInputStream(), "POST");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.ISO_8859_1);
  }
}
