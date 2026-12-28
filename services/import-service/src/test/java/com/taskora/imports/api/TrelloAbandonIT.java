package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.AbandonTestBase;
import com.taskora.imports.support.FakeBoard;
import com.taskora.imports.support.FakeBoard.Reply;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.RowProbe;
import com.taskora.imports.support.Sentinels;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-014 et 064 (critiques) — « laisser sur Trello » par la route {@code DELETE}. */
@ExtendWith(OutputCaptureExtension.class)
@Import(RowProbe.class)
class TrelloAbandonIT extends AbandonTestBase {
  private static final String INTERNAL = "{\"error\":\"Erreur interne du serveur.\"}";

  @BeforeEach
  void resetRows() {
    RowProbe.reset();
  }

  /** L'horloge est partagée entre les tests : le temps réel reprend même après un échec. */
  @AfterEach
  void resumeClock() {
    CLOCK.resume();
  }

  private static JsonNode state(long pending, long done, long failed, long bytes) {
    return tree(
        "{\"pending\":%d,\"done\":%d,\"failed\":%d,\"total\":%d,\"pendingBytes\":%d,\"failures\":[]}"
            .formatted(pending, done, failed, pending + done + failed, bytes));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-014 trois fichiers, en attente et en échec : envoyés tels quels à board puis"
          + " retirés ; les copiés restent")
  void threeFiles() {
    long first = file(BOARD_ID, CARD_2, 1, "b.png");
    long failed = file(2);
    set(failed, "status = 'failed', error = 'x'");
    file(BOARD_ID, CARD, 3, "a](b) é 😀.png");
    long done = file(4);
    set(done, "status = 'done'");
    long other = file(OTHER_BOARD_ID, 70020, 5, "autre.bin");
    List<String> expected = expectedItems();

    JsonNode response = abandonOk();

    assertThat(response).isEqualTo(state(0, 1, 0, 0));
    assertThat(BOARD.requests()).hasSize(1);
    FakeBoard.Received sent = BOARD.requests().getFirst();
    assertThat(sent.path()).isEqualTo("/internal/imports/trello/7001/abandon");
    assertThat(items(sent)).containsExactlyElementsOf(expected);
    assertThat(expected).hasSize(3).last().asString().startsWith(CARD_2 + "|b.png|");
    assertThat(
            ImportDatabase.count(
                "SELECT COUNT(*) FROM taskora.trello_import_file WHERE id IN (?, ?)",
                first,
                failed))
        .isZero();
    assertRow(done, "done", null);
    assertRow(other, "pending", null);
    assertThat(claims()).isZero();
    assertThat(downloads()).isZero();
    assertThat(ATTACHMENT.connections()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-014 rien à laisser : 200 et aucun appel à board")
  void emptyQueue() {
    long done = file(1);
    set(done, "status = 'done'");

    assertThat(abandonOk()).isEqualTo(state(0, 1, 0, 0));
    assertThat(BOARD.connections()).isZero();
  }

  @ParameterizedTest
  @ValueSource(ints = {499, 500, 501, 1000})
  @DisplayName("SC-IMPORT-053 pages de 500 fichiers au plus, lignes lues comptées")
  void pageBounds(int count) {
    files(1, count, "pending", 10);
    List<String> expected = expectedItems();

    abandonOk();

    List<Integer> sizes = BOARD.requests().stream().map(r -> items(r).size()).toList();
    List<Integer> pages = new ArrayList<>();
    for (int left = count; left > 0; left -= 500) {
      pages.add(Math.min(500, left));
    }
    assertThat(sizes).isEqualTo(pages);
    assertThat(BOARD.requests().stream().flatMap(r -> items(r).stream()).toList())
        .containsExactlyElementsOf(expected);
    assertThat(RowProbe.rowsWith("url")).allSatisfy(n -> assertThat(n).isLessThanOrEqualTo(500));
    assertThat(queued()).isZero();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-064 1 200 fichiers sur 3 cartes, un en cours de copie ailleurs : triés par carte"
          + " puis id, chacun une fois, le pris reste")
  void twelveHundredFiles() {
    threeCards(1200);
    long held =
        ImportDatabase.count(
            "SELECT MIN(id) FROM taskora.trello_import_file WHERE board_id = 7001");
    claim(held, 120, "autre-passe");
    List<String> expected = new ArrayList<>(expectedItems());
    String kept =
        ImportDatabase.query(
                "SELECT CONCAT(card_id, '|', name, '|', url) AS i FROM taskora.trello_import_file"
                    + " WHERE id = ?",
                held)
            .getFirst()
            .get("i")
            .toString();
    expected.remove(kept);

    JsonNode response = abandonOk();

    assertThat(response).isEqualTo(state(1, 0, 0, 10));
    assertThat(BOARD.requests()).hasSize(3);
    assertThat(BOARD.requests()).allSatisfy(r -> assertThat(items(r)).hasSizeBetween(1, 500));
    assertThat(BOARD.requests().stream().flatMap(r -> items(r).stream()).toList())
        .containsExactlyElementsOf(expected);
    assertRow(held, "pending", null);
    assertThat(claims()).as("la seule prise restante est celle de l'autre passe").isEqualTo(1);
  }

  @Test
  @DisplayName("SC-IMPORT-064 panne de board après la première page : 500, puis reprise sans perte")
  void boardFailsAfterOnePage() {
    threeCards(1200);
    List<String> expected = expectedItems();
    BOARD.script(Reply.noContent(), Reply.error(500));

    HttpResponse<String> first = abandon(BOARD_ID);

    assertThat(first.statusCode()).as(first.body()).isEqualTo(500);
    assertThat(tree(first.body())).isEqualTo(tree(INTERNAL));
    assertThat(queued()).isEqualTo(700);
    assertThat(expectedItems()).containsExactlyElementsOf(expected.subList(500, 1200));
    assertThat(claims()).isZero();
    assertThat(BOARD.requests()).hasSize(2);

    BOARD.reset();
    assertThat(abandonOk()).isEqualTo(state(0, 0, 0, 0));
    assertThat(BOARD.requests().stream().flatMap(r -> items(r).stream()).toList())
        .containsExactlyElementsOf(expected.subList(500, 1200));
  }

  static Stream<Arguments> boardFailures() {
    return Stream.of(
        Arguments.of("200", Reply.of(200, "{}")),
        Arguments.of("302", Reply.of(302, "{}")),
        Arguments.of("400", Reply.error(400)),
        Arguments.of("401", Reply.error(401)),
        Arguments.of("404", Reply.error(404)),
        Arguments.of("413", Reply.error(413)),
        Arguments.of("500", Reply.error(500)),
        Arguments.of("503", Reply.error(503)),
        Arguments.of("coupure", Reply.cut()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("boardFailures")
  @DisplayName("SC-IMPORT-064 board en échec : 500, aucun lien perdu, aucune prise, journal muet")
  void boardFailure(String label, Reply reply, CapturedOutput output) {
    String marker = "MARQUE-ABANDON-PANNE";
    long pending = file(BOARD_ID, CARD, 1, marker);
    long failed = file(2);
    set(failed, "status = 'failed', error = 'x'");
    BOARD.script(reply, reply);
    int before = output.getAll().length();

    HttpResponse<String> r = abandon(BOARD_ID);

    assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
    assertThat(tree(r.body())).isEqualTo(tree(INTERNAL));
    assertRow(pending, "pending", null);
    assertRow(failed, "failed", "x");
    assertThat(claims()).isZero();
    assertThat(output.getAll().substring(before))
        .doesNotContain(marker, fileUrl(1), Sentinels.SECRET_TO_BOARD);
  }

  @ParameterizedTest
  @ValueSource(ints = {200, 500})
  @DisplayName("SC-IMPORT-053 réponse de board de 64 Mio : 500, non vidée, file intacte")
  void hugeBoardResponse(int status) {
    long id = file(1);
    BOARD.script(Reply.flood(status, 64L * 1024 * 1024));

    HttpResponse<String> r = abandon(BOARD_ID);

    assertThat(r.statusCode()).as(r.body()).isEqualTo(500);
    assertThat(BOARD.written()).as("réponse non vidée").isLessThan(16L * 1024 * 1024);
    assertRow(id, "pending", null);
    assertThat(claims()).isZero();
  }

  @ParameterizedTest(name = "{0} s")
  @ValueSource(ints = {44, 46})
  @DisplayName(
      "SC-IMPORT-064 limite de 45 s : à 44 s la page suivante part, à 46 s la réponse donne le reste")
  void timeLimit(int seconds) {
    // Le temps réel de la base ne compte pas dans les 45 s : seule l'avance du test les consomme.
    CLOCK.freeze();
    files(1, 1200, "pending", 10);
    BOARD.onRequest(r -> {
      if (BOARD.requests().size() == 1) {
        CLOCK.advance(Duration.ofSeconds(seconds));
      }
    });

    JsonNode response = abandonOk();

    int sent = seconds < 45 ? 1200 : 500;
    assertThat(BOARD.requests().stream().mapToInt(r -> items(r).size()).sum()).isEqualTo(sent);
    assertThat(response).isEqualTo(state(1200L - sent, 0, 0, 10L * (1200 - sent)));
    assertThat(claims()).isZero();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-064 la page envoyée est prise : un transfert simultané ne télécharge rien")
  void pageIsClaimed() throws Exception {
    files(1, 3, "pending", 10);
    trello(ok("contenu"));
    CountDownLatch release = new CountDownLatch(1);
    BOARD.script(Reply.heldNoContent(release));
    CompletableFuture<HttpResponse<String>> abandon =
        CompletableFuture.supplyAsync(() -> abandon(BOARD_ID));
    try {
      assertThat(BOARD.awaitRequest(Duration.ofSeconds(15))).as("page envoyée à board").isTrue();
      assertThat(claims()).isEqualTo(3);

      JsonNode pass = pass();

      assertThat(retryAfter(pass)).isEqualTo(5);
      assertThat(downloads()).isZero();
    } finally {
      release.countDown();
    }
    assertThat(abandon.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
    assertThat(queued()).isZero();
    assertThat(claims()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-064 un fichier réellement en cours de copie finit d'être copié (Q-T2-4)")
  void fileBeingCopiedIsKept() throws Exception {
    long copying = file(1);
    long waiting = file(2);
    trello(ok("contenu"));
    CountDownLatch arrived = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ATTACHMENT.onCall(c -> {
      if (arrived.getCount() > 0) {
        arrived.countDown();
        try {
          release.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
    });
    CompletableFuture<HttpResponse<String>> pass =
        CompletableFuture.supplyAsync(() -> transfer(BOARD_ID));
    try {
      assertThat(arrived.await(15, TimeUnit.SECONDS)).isTrue();

      JsonNode response = abandonOk();

      assertThat(response.get("pending").asInt()).isEqualTo(1);
      assertThat(BOARD.requests()).hasSize(1);
      assertThat(items(BOARD.requests().getFirst())).singleElement().asString().contains("f2.bin");
    } finally {
      release.countDown();
    }
    assertThat(pass.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
    assertRow(copying, "done", null);
    assertThat(
            ImportDatabase.count(
                "SELECT COUNT(*) FROM taskora.trello_import_file WHERE id = ?", waiting))
        .isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-054 une prise expirée est reprise par l'abandon")
  void expiredClaim() {
    claim(file(1), -1, "morte");

    assertThat(abandonOk()).isEqualTo(state(0, 0, 0, 0));
    assertThat(BOARD.requests()).hasSize(1);
    assertThat(claims()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-064 tout est pris ailleurs : 200, état restant, aucun appel à board")
  void everythingClaimed() {
    claim(file(1), 120, "autre");

    assertThat(abandonOk()).isEqualTo(state(1, 0, 0, 10));
    assertThat(BOARD.connections()).isZero();
    assertThat(claims()).isEqualTo(1);
  }
}
