package com.taskora.imports.adapter.out.internal;

import static com.taskora.imports.support.Exports.MIB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.FakeBoard;
import com.taskora.imports.support.FakeBoard.Reply;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.Sentinels;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-IMPORT-040 et 044 : bornes de la commande et échanges avec board (I-ADR-11 points 2 et 5). */
class HttpBoardImportClientTest {
  private static final int MAX = 64 * MIB;
  private static final int COMMENTS = 64;

  private final FakeBoard board = new FakeBoard();
  private final BoardImportPort client =
      new HttpBoardImportClient(board.url(), Sentinels.SECRET_TO_BOARD);

  @AfterEach
  void stop() {
    board.close();
  }

  private static TrelloImportCommand command(List<TrelloImportCommand.Comment> comments) {
    return new TrelloImportCommand(
        1,
        1,
        new TrelloImportCommand.Board("Borne", null, "ocean"),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        comments,
        List.of(),
        List.of(),
        0);
  }

  /** 64 commentaires dont les contenus totalisent {@code characters} caractères ASCII. */
  private static TrelloImportCommand filled(int characters) {
    List<TrelloImportCommand.Comment> comments = new ArrayList<>();
    String part = "a".repeat(characters / COMMENTS);
    for (int i = 0; i < COMMENTS; i++) {
      String content = i == 0 ? part + "a".repeat(characters % COMMENTS) : part;
      comments.add(new TrelloImportCommand.Comment(0, 1, null, content, "2025-01-01 00:00:00"));
    }
    return command(comments);
  }

  /** Nombre de caractères donnant une commande sérialisée de 64 Mio, mesuré à l'envoi. */
  private int charactersForTheBound() {
    client.apply(filled(0));
    int empty = board.requests().getFirst().body().length;
    board.reset();
    return MAX - empty;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-040 — commande de 64 Mio exactement : envoyée, avec un Content-Length exact")
  void exactlyTheBound() {
    int characters = charactersForTheBound();
    assertThat(client.apply(filled(characters))).isEqualTo(new BoardImportPort.Result(77, 3));
    FakeBoard.Received request = board.requests().getFirst();
    assertThat(request.body()).hasSize(MAX);
    assertThat(request.header("Content-Length")).isEqualTo(Integer.toString(MAX));
    assertThat(request.header("Transfer-Encoding")).isNull();
  }

  @Test
  @DisplayName("SC-IMPORT-040 — 64 Mio + 1 octet : 400, aucune connexion ouverte vers board")
  void oneByteOver() {
    TrelloImportCommand command = filled(charactersForTheBound() + 1);
    assertThatThrownBy(() -> client.apply(command))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
    assertThat(board.connections()).isZero();
  }

  private static TrelloImportCommand small() {
    return filled(64);
  }

  private void assertSameRequestTwice() {
    assertThat(board.requests()).hasSize(2);
    FakeBoard.Received first = board.requests().getFirst();
    FakeBoard.Received second = board.requests().get(1);
    String key = first.header("Idempotency-Key");
    assertThat(key).isNotNull();
    assertThat(UUID.fromString(key).toString()).isEqualTo(key);
    assertThat(second.header("Idempotency-Key")).isEqualTo(key);
    assertThat(second.body()).isEqualTo(first.body());
    assertThat(second.header("X-Internal-Secret")).isEqualTo(Sentinels.SECRET_TO_BOARD);
  }

  @Test
  @DisplayName("SC-IMPORT-044 — une clé d'idempotence (UUID) par import, nouvelle à chaque import")
  void oneKeyPerImport() {
    client.apply(small());
    client.apply(small());
    assertThat(board.requests()).hasSize(2);
    List<String> keys = board.requests().stream().map(r -> r.header("Idempotency-Key")).toList();
    assertThat(keys).doesNotContainNull().doesNotHaveDuplicates();
    keys.forEach(k -> assertThat(UUID.fromString(k).toString()).isEqualTo(k));
    assertThat(board.requests().getFirst().path()).isEqualTo("/internal/imports/trello");
    assertThat(board.requests().getFirst().method()).isEqualTo("POST");
  }

  static Stream<Arguments> lostAnswers() {
    return Stream.of(
        Arguments.of("coupure sans réponse", Reply.cut()),
        Arguments.of("réponse tronquée", Reply.truncated()),
        Arguments.of("502", Reply.error(502)),
        Arguments.of("503", Reply.error(503)),
        Arguments.of("504", Reply.error(504)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("lostAnswers")
  @DisplayName(
      "SC-IMPORT-044 — réponse perdue : un seul rejeu après 1 s, même clé, même corps, 200 accepté")
  void replayedOnce(String what, Reply lost) {
    board.script(lost, Reply.of(200, "{\"boardId\":12,\"cardLinks\":2}"));
    long start = System.nanoTime();
    assertThat(client.apply(small())).isEqualTo(new BoardImportPort.Result(12, 2));
    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .isGreaterThanOrEqualTo(Duration.ofMillis(900));
    assertSameRequestTwice();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("lostAnswers")
  @DisplayName("SC-IMPORT-044 — deux échecs de suite : erreur, jamais un troisième envoi")
  void neverAThirdAttempt(String what, Reply lost) {
    board.script(lost, lost, Reply.created(1, 0));
    assertThatThrownBy(() -> client.apply(small()))
        .isInstanceOf(RuntimeException.class)
        .isNotInstanceOf(ImportValidationException.class);
    assertSameRequestTwice();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {400, 401, 404, 409, 413, 500})
  @DisplayName("SC-IMPORT-044 — toute autre réponse : défaut interne, aucun rejeu")
  void otherStatusesNotReplayed(int status) {
    board.script(Reply.error(status));
    assertThatThrownBy(() -> client.apply(small()))
        .isInstanceOf(RuntimeException.class)
        .isNotInstanceOf(ImportValidationException.class);
    assertThat(board.requests()).hasSize(1);
  }
}
