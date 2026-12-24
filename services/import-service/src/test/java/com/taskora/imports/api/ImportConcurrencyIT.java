package com.taskora.imports.api;

import static com.taskora.imports.support.Exports.MIB;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.FakeBoard.Reply;
import com.taskora.imports.support.ImportWebTestBase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-IMPORT-041 — un import à la fois. La place est tenue en retenant la réponse de board ; un
 * envoi en attente n'envoie que ses en-têtes : s'il reçoit 503, son corps n'a pas été attendu.
 */
class ImportConcurrencyIT extends ImportWebTestBase {
  private static final String BUSY = "Un autre import est en cours. Réessayez dans une minute.";
  private static final Duration SOON = Duration.ofSeconds(15);

  private static byte[] small() {
    return Exports.bytes(Exports.oneCard());
  }

  private CompletableFuture<HttpResponse<String>> hold(CountDownLatch release, byte[] export) {
    BOARD.script(Reply.held(release));
    CompletableFuture<HttpResponse<String>> first =
        sendAsync(upload(token(), multipart("file", "export.json", export)));
    assertThat(BOARD.awaitRequest(Duration.ofSeconds(30)))
        .as("le premier import atteint board (%s)", first.getNow(null))
        .isTrue();
    return first;
  }

  private static long size(Path directory) {
    try (Stream<Path> files = Files.walk(directory)) {
      return files.filter(Files::isRegularFile).mapToLong(p -> p.toFile().length()).sum();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private void assertImportsAgain() {
    long start = System.nanoTime();
    HttpResponse<String> r = importFile(small());
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(SOON);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-041 — place prise : 9 envois reçoivent 503 après 20 s sans être lus ; /check et le 401 restent servis ; /tmp ≤ 21 Mio")
  void othersWaitThenGet503() {
    CountDownLatch release = new CountDownLatch(1);
    CompletableFuture<HttpResponse<String>> first;
    try {
      first = hold(release, Exports.padded(Exports.oneCard(), 20 * MIB));
      long start = System.nanoTime();
      List<Socket> waiting = new ArrayList<>();
      for (int i = 0; i < 9; i++) {
        waiting.add(rawUpload("Bearer " + token(), 20 * MIB, new byte[0]));
      }
      assertThat(check(token(), "{}").statusCode()).as("/check servi").isEqualTo(400);
      assertThat(send(upload(null, multipart("file", "e.json", small()))).statusCode())
          .as("sans jeton : 401 sans attendre la place")
          .isEqualTo(401);
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(SOON);
      assertThat(size(UPLOADS)).as("un seul fichier reçu").isLessThanOrEqualTo(21L * MIB);
      for (Socket socket : waiting) {
        String response = rawResponse(socket);
        assertThat(response).startsWith("HTTP/1.1 503").contains("{\"error\":\"" + BUSY + "\"}");
      }
      assertThat(Duration.ofNanos(System.nanoTime() - start))
          .isBetween(Duration.ofSeconds(19), Duration.ofSeconds(40));
      assertThat(BOARD.requests()).hasSize(1);
    } finally {
      release.countDown();
    }
    assertThat(first.join().statusCode()).isEqualTo(201);
    assertImportsAgain();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-041 — 10 envois simultanés de 20 Mio : un seul traité à la fois, 201 ou 503, aucun 500")
  void tenSimultaneousUploads() {
    byte[] body = multipart("file", "export.json", Exports.padded(Exports.oneCard(), 20 * MIB));
    Reply slow = Reply.slow(Duration.ofMillis(500));
    BOARD.script(slow, slow, slow, slow, slow, slow, slow, slow, slow, slow);
    List<CompletableFuture<HttpResponse<String>>> all = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      all.add(sendAsync(upload(token(), body)));
    }
    List<Integer> statuses = all.stream().map(f -> f.join().statusCode()).toList();
    assertThat(statuses).isSubsetOf(201, 503).contains(201);
    assertThat(BOARD.maxConcurrent()).as("un import à la fois").isEqualTo(1);
    assertThat(BOARD.requests()).hasSize((int) statuses.stream().filter(s -> s == 201).count());
    assertImportsAgain();
  }

  @Test
  @DisplayName("SC-IMPORT-041 — place rendue après un refus, un envoi trop gros et une exception")
  void releasedAfterRefusalAndException() {
    assertThat(
            importFile("pas du json".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .statusCode())
        .isEqualTo(400);
    assertImportsAgain();
    assertThat(importFile(Exports.padded(Exports.oneCard(), 22 * MIB)).statusCode()).isEqualTo(400);
    assertImportsAgain();
    BOARD.script(Reply.error(500));
    assertThat(importFile(small()).statusCode()).isEqualTo(500);
    assertImportsAgain();
  }

  @Test
  @DisplayName("SC-IMPORT-041 — place rendue quand le client abandonne au milieu de l'envoi")
  void releasedAfterClientAbort() throws IOException {
    byte[] body = multipart("file", "export.json", small());
    Socket socket =
        rawUpload(
            "Bearer " + token(), body.length + 1_000_000L, java.util.Arrays.copyOf(body, 100));
    socket.close();
    assertImportsAgain();
  }
}
