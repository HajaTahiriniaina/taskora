package com.taskora.gateway.cors;

import static com.taskora.gateway.cors.CorsAssertions.ANDROID;
import static com.taskora.gateway.cors.CorsAssertions.IOS;
import static com.taskora.gateway.cors.CorsAssertions.assertCors;
import static com.taskora.gateway.cors.CorsAssertions.assertNoCors;
import static com.taskora.gateway.cors.CorsAssertions.origin;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-MOB-002, SC-MOB-003 : deux requêtes en pipeline ; le 400 de la seconde suit son propre {@code
 * Origin}, jamais celui de la première.
 */
class CorsPipelinedFramingTest extends AbstractCorsTest {

  static Stream<Arguments> pairs() {
    return Stream.of(
        Arguments.of(ANDROID, null),
        Arguments.of(ANDROID, "https://localhost.exemple.com"),
        Arguments.of(null, ANDROID),
        Arguments.of(ANDROID, IOS));
  }

  private static String line(String value) {
    return value == null ? "" : origin(value) + "\r\n";
  }

  private static void assertOrigin(RawHttp.Response r, String value) {
    if (ANDROID.equals(value) || IOS.equals(value)) {
      assertCors(r, value);
    } else {
      assertNoCors(r);
    }
  }

  @ParameterizedTest(name = "première {0}, seconde mal formée {1}")
  @MethodSource("pairs")
  @DisplayName("SC-MOB-002, SC-MOB-003 pipeline : CORS selon l'Origin de chaque requête")
  void eachResponseFollowsItsOwnOrigin(String first, String second) throws IOException {
    // La première réponse est encore due quand la seconde requête est lue.
    stub("IDENTITY", "/api/me", answer(200).withFixedDelay(200).withBody("moi"));
    String host = "Host: taskora.test\r\n" + auth() + "\r\n";
    String requests =
        "GET /api/me HTTP/1.1\r\n"
            + host
            + line(first)
            + "\r\n"
            + "POST /api/boards HTTP/1.1\r\n"
            + host
            + line(second)
            + "Transfer-Encoding: chunked\r\n\r\n"
            + "zz\r\nhello\r\n0\r\n\r\n";

    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      socket.getOutputStream().write(bytes(requests));
      socket.getOutputStream().flush();
      InputStream in = socket.getInputStream();
      RawHttp.Response ok = RawHttp.read(in, "GET");
      RawHttp.Response refused = RawHttp.read(in, "POST");

      assertThat(ok.status()).isEqualTo(200);
      assertThat(refused.status()).isEqualTo(400);
      assertOrigin(refused, second);
      assertOrigin(ok, first);
    }
  }
}
