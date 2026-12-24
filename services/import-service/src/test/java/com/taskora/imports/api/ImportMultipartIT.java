package com.taskora.imports.api;

import static com.taskora.imports.support.Exports.MIB;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.ImportWebTestBase;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-041 (revue M1) — tout multipart hors de {@code POST /api/import/trello} est refusé sans
 * être écrit sur disque. Les envois sont retenus avant leur dernier Kio : ce que le serveur écrit
 * alors reste visible dans le répertoire de multipart.
 */
class ImportMultipartIT extends ImportWebTestBase {
  private static final int SENDERS = 10;
  private static final int TAIL = 1024;

  static Stream<Arguments> otherRoutes() {
    return Stream.of(
        Arguments.of("POST", CHECK),
        Arguments.of("PUT", IMPORT),
        Arguments.of("PUT", CHECK),
        Arguments.of("PATCH", IMPORT),
        Arguments.of("POST", IMPORT + "/inconnu"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("otherRoutes")
  @DisplayName(
      "SC-IMPORT-041 — 10 multiparts simultanés de 20 Mio hors de la route d'import : /tmp ≤ 21 Mio, 4xx sans 5xx, un import légitime passe pendant ce temps")
  void multipartElsewhereIsNeverStored(String method, String path) throws Exception {
    byte[] body = multipart("file", "export.json", Exports.padded(Exports.oneCard(), 20 * MIB));
    List<Socket> sockets = new ArrayList<>();
    List<Thread> senders = new ArrayList<>();
    AtomicLong peak = new AtomicLong();
    CountDownLatch done = new CountDownLatch(1);
    Thread watcher = Thread.ofPlatform().daemon().start(() -> watch(peak, done));
    try {
      for (int i = 0; i < SENDERS; i++) {
        Socket socket = open(method, path, body.length);
        sockets.add(socket);
        senders.add(Thread.ofVirtual().start(() -> write(socket, body, 0, body.length - TAIL)));
      }
      for (Thread sender : senders) {
        assertThat(sender.join(Duration.ofSeconds(60))).as("envoi absorbé").isTrue();
      }
      peak.accumulateAndGet(size(), Math::max);

      HttpResponse<String> legitimate = importFile(Exports.bytes(Exports.oneCard()));

      assertThat(peak.get()).as("octets écrits dans /tmp").isLessThanOrEqualTo(21L * MIB);
      assertThat(legitimate.statusCode()).as(legitimate.body()).isEqualTo(201);
      for (Socket socket : sockets) {
        write(socket, body, body.length - TAIL, TAIL);
        assertThat(rawResponse(socket)).startsWith("HTTP/1.1 4");
      }
      assertThat(BOARD.requests()).as("seul l'import légitime atteint board").hasSize(1);
    } finally {
      done.countDown();
      watcher.join();
      for (Socket socket : sockets) {
        socket.close();
      }
    }
  }

  private Socket open(String method, String path, int length) throws IOException {
    Socket socket = new Socket();
    socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
    socket.setSoTimeout(45_000);
    String head =
        method
            + " "
            + path
            + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: multipart/form-data; boundary="
            + BOUNDARY
            + "\r\nContent-Length: "
            + length
            + "\r\nAuthorization: Bearer "
            + token()
            + "\r\nConnection: close\r\n\r\n";
    socket.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
    return socket;
  }

  private static void write(Socket socket, byte[] body, int offset, int length) {
    try {
      OutputStream out = socket.getOutputStream();
      out.write(body, offset, length);
      out.flush();
    } catch (IOException ignored) {
      // le serveur a pu refuser et fermer : la réponse est contrôlée ensuite
    }
  }

  private static void watch(AtomicLong peak, CountDownLatch done) {
    try {
      do {
        peak.accumulateAndGet(size(), Math::max);
      } while (!done.await(20, TimeUnit.MILLISECONDS));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static long size() {
    File[] files = UPLOADS.toFile().listFiles();
    if (files == null) {
      throw new UncheckedIOException(new IOException("répertoire de multipart illisible"));
    }
    long total = 0;
    for (File file : files) {
      total += file.length();
    }
    return total;
  }
}
