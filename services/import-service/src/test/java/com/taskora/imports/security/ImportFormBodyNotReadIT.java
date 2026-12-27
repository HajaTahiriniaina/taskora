package com.taskora.imports.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ImportWebTestBase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-053 (critique), B2 de la revue : sans jeton, un corps {@code PUT}, {@code PATCH} ou
 * {@code DELETE} n'est lu sur aucune route. Le test annonce 2 Go, envoie 0 octet et attend la
 * réponse : elle ne peut venir que si le service n'attend pas le corps.
 */
class ImportFormBodyNotReadIT extends ImportWebTestBase {
  private static final long ANNOUNCED = 2L * 1024 * 1024 * 1024;
  private static final String FORM = "application/x-www-form-urlencoded";

  static Stream<Arguments> requests() {
    List<Arguments> out = new ArrayList<>();
    for (String method : List.of("PUT", "PATCH", "DELETE")) {
      for (String path :
          List.of("/api/boards/7001/trello-files", "/nimporte", "/api/import/trello")) {
        out.add(Arguments.of(method, path));
      }
    }
    return out.stream();
  }

  /** Statut reçu alors qu'aucun octet du corps n'est parti ; 0 si aucune réponse en 10 s. */
  private int statusWithoutBody(String method, String path, String contentType) {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
      socket.setSoTimeout(10_000);
      String head =
          method
              + " "
              + path
              + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Type: "
              + contentType
              + "\r\nContent-Length: "
              + ANNOUNCED
              + "\r\n\r\n";
      OutputStream out = socket.getOutputStream();
      out.write(head.getBytes(StandardCharsets.US_ASCII));
      out.flush();
      ByteArrayOutputStream line = new ByteArrayOutputStream();
      InputStream in = socket.getInputStream();
      try {
        for (int b = in.read(); b >= 0 && b != '\n'; b = in.read()) {
          line.write(b);
        }
      } catch (SocketTimeoutException e) {
        return 0;
      }
      String status = line.toString(StandardCharsets.US_ASCII);
      return status.isEmpty() ? 0 : Integer.parseInt(status.split(" ")[1]);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("requests")
  @DisplayName(
      "SC-IMPORT-053 B2 corps urlencodé sans jeton : réponse rendue avec 0 octet de corps envoyé")
  void formBodyNeverRead(String method, String path) {
    int json = statusWithoutBody(method, path, "application/json");
    assertThat(json).as("témoin JSON").isIn(401, 404, 405);

    assertThat(statusWithoutBody(method, path, FORM))
        .as("réponse sans corps envoyé (0 : le service attend le corps)")
        .isEqualTo(json);
  }
}
