package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import com.taskora.board.support.ImportSocket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-IMPORT-040 (côté board) — 64 Mio au plus ; un import à la fois (I-ADR-10 point 8, contrat :
 * attente de 90 s puis 503), place rendue dans tous les cas.
 */
class TrelloImportLimitsIT extends ImportApiTestBase {
  private static final int LIMIT = 64 * 1024 * 1024;

  /** Corps retenu : assez grand pour dépasser les tampons du réseau local. */
  private static final int HELD = 16 * 1024 * 1024;

  private static final int SENT = 12 * 1024 * 1024;
  private static final String TOO_LARGE = "Commande trop volumineuse.";

  @ParameterizedTest(name = "chunked={0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "SC-IMPORT-040 — 64 Mio + 1 octet : 413, avec ou sans Content-Length, rien d'écrit, service disponible ensuite")
  void tooLarge(boolean chunked) {
    Map<String, Object> before = everything();
    byte[] body = ImportCommands.padded(ImportCommands.small(), LIMIT + 1);
    try (ImportSocket socket = new ImportSocket(port, SECRET, key(), chunked ? -1 : body.length)) {
      socket.writeInBackground(body, chunked);
      ImportSocket.Answer answer = socket.answer();
      assertThat(answer.status()).as(answer.rest()).isEqualTo(413);
      assertThat(answer.rest()).contains(TOO_LARGE);
    }
    assertNothingWritten(before);
    created(apply(ImportCommands.small()));
  }

  @ParameterizedTest(name = "chunked={0}")
  @ValueSource(booleans = {false, true})
  @DisplayName("SC-IMPORT-040 — exactement 64 Mio : accepté (201), avec ou sans Content-Length")
  void exactLimit(boolean chunked) {
    byte[] body = ImportCommands.padded(ImportCommands.small(), LIMIT);
    try (ImportSocket socket = new ImportSocket(port, SECRET, key(), chunked ? -1 : body.length)) {
      socket.writeInBackground(body, chunked);
      ImportSocket.Answer answer = socket.answer();
      assertThat(answer.status()).as(answer.rest()).isEqualTo(201);
    }
    assertThat(boardsNamed("Petit import")).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-040 — clé contrôlée avant la taille : sans Idempotency-Key, 64 Mio + 1 → 400, pas 413")
  void keyBeforeSize() {
    byte[] body = ImportCommands.padded(ImportCommands.small(), LIMIT + 1);
    try (ImportSocket socket = new ImportSocket(port, SECRET, null, body.length)) {
      socket.writeInBackground(body, false);
      ImportSocket.Answer answer = socket.answer();
      assertThat(answer.status()).as(answer.rest()).isEqualTo(400);
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-040 — un import à la fois : le second attend tant que le premier est lu, puis les deux réussissent")
  void oneAtATime() throws Exception {
    byte[] large = ImportCommands.padded(ImportCommands.small(), HELD);
    byte[] body = ImportCommands.bytes(ImportCommands.small());
    try (ImportSocket first = new ImportSocket(port, SECRET, key(), large.length)) {
      first.hold(large, SENT);
      CompletableFuture<HttpResponse<String>> second = applyAsync(key(), body);
      assertThatThrownBy(() -> second.get(3, TimeUnit.SECONDS))
          .as("le second attend tant que le premier est lu")
          .isInstanceOf(TimeoutException.class);
      first.write(large, SENT, large.length - SENT);
      assertThat(first.answer().status()).isEqualTo(201);
      assertThat(second.get(60, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
    }
  }

  @Tag("concurrency")
  @Test
  @DisplayName(
      "SC-IMPORT-040 — place occupée plus de 90 s : 503 « Un autre import est en cours. », rien d'écrit, rejouable avec la même clé")
  void busyAfterNinetySeconds() throws Exception {
    byte[] body = ImportCommands.padded(ImportCommands.small(), HELD);
    byte[] other = ImportCommands.bytes(ImportCommands.small());
    String otherKey = key();
    try (ImportSocket first = new ImportSocket(port, SECRET, key(), body.length)) {
      first.hold(body, SENT);
      long start = System.nanoTime();
      CompletableFuture<HttpResponse<String>> second = applyAsync(otherKey, other);
      int sent = SENT;
      HttpResponse<String> refused = null;
      while (refused == null) {
        try {
          refused = second.get(10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
          first.write(body, sent++, 1); // le premier reste vivant (délai de lecture de Tomcat)
          assertThat(Duration.ofNanos(System.nanoTime() - start))
              .isLessThan(Duration.ofSeconds(120));
        }
      }
      assertThat(Duration.ofNanos(System.nanoTime() - start))
          .isGreaterThanOrEqualTo(Duration.ofSeconds(89));
      assertThat(refused.statusCode()).as(refused.body()).isEqualTo(503);
      assertThat(json(refused.body()).get("error").asString())
          .isEqualTo("Un autre import est en cours.");
      assertThat(boardsNamed("Petit import")).isZero();
      first.write(body, sent, body.length - sent);
      assertThat(first.answer().status()).isEqualTo(201);
    }
    created(apply(otherKey, other));
  }

  @Test
  @DisplayName("SC-IMPORT-040 — place rendue après un envoi coupé, un refus 400 et une erreur 500")
  void slotReturned() throws Exception {
    byte[] large = ImportCommands.padded(ImportCommands.small(), HELD);
    byte[] body = ImportCommands.bytes(ImportCommands.small());
    try (ImportSocket aborted = new ImportSocket(port, SECRET, key(), large.length)) {
      aborted.hold(large, SENT);
    }
    assertThat(applyAsync(key(), body).get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(201);

    assertStatus(apply(key(), "{".getBytes(StandardCharsets.UTF_8)), 400);
    assertThat(applyAsync(key(), body).get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(201);

    BoardDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER taskora.it_fault BEFORE INSERT ON taskora.board FOR EACH ROW"
                + " SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne de test'"));
    try {
      assertStatus(apply(key(), body), 500);
    } finally {
      BoardDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.it_fault"));
    }
    assertThat(applyAsync(key(), body).get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
  }
}
