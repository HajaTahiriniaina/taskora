package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.Together;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-MOB-034 — 2 000 cartes et 10 000 commentaires : taille et durée d'une copie, puis douze copies
 * demandées à la fois. Les mesures sont écrites dans le journal du test.
 */
@Tag("volume")
class BoardSnapshotVolumeIT extends T2ApiTestBase {
  private static final int CARDS = 2_000;
  private static final int COMMENTS = 10_000;
  private static final int AT_ONCE = 12;
  private static final Duration TARGET = Duration.ofSeconds(2);

  private record Copy(int status, byte[] body, String etag, Duration time) {}

  /** Textes variés (MD5 de chaque ligne) : la compression mesurée n'est pas flatteuse. */
  private static void load() {
    String words =
        "CONCAT(MD5(seq), ' ', MD5(seq * 7), ' été ', MD5(seq * 13), ' ', MD5(seq * 17))";
    BoardDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.card WHERE board_id = 2101",
            "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
                + " priority, created_at, list_id, created_by_id, number, board_id,"
                + " cover_attachment_id, archived_at, deleted_at, deleted_by_id)"
                + " SELECT 200000 + seq, CONCAT('Carte ', MD5(seq)), CONCAT('<p>', "
                + words
                + ", '</p><p>', "
                + words
                + ", '</p>'), seq, '2026-12-01 10:00:00', 0, NULL, 'high', '2026-11-02 10:00:00',"
                + " 2201 + seq MOD 4, 1, 1000 + seq, 2101, NULL, NULL, NULL, NULL FROM seq_1_to_"
                + CARDS,
            "INSERT INTO taskora.comment (content, created_at, card_id, author_id, external_author)"
                + " SELECT CONCAT('<p>', "
                + words
                + ", '</p>'), TIMESTAMPADD(SECOND, seq, '2026-11-03 10:00:00'), 200001 + seq MOD "
                + CARDS
                + ", 1 + seq MOD 4, IF(seq MOD 3 = 0, 'Camille', NULL) FROM seq_1_to_"
                + COMMENTS,
            "INSERT INTO taskora.checklist_item (content, done, position, card_id)"
                + " SELECT MD5(seq), seq MOD 2, seq, 200001 + seq MOD "
                + CARDS
                + " FROM seq_1_to_6000",
            "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at, card_id,"
                + " uploader_id, comment_id, thumb_key, preview_key)"
                + " SELECT CONCAT(MD5(seq), '.png'), CONCAT('2026/12/', MD5(seq), '.png'),"
                + " 'image/png', seq, '2026-11-03 10:00:00', 200001 + seq MOD "
                + CARDS
                + ", 1, NULL, CONCAT('2026/12/', MD5(seq), '/thumb.webp'), NULL FROM seq_1_to_3000",
            "INSERT INTO taskora.card_label (card_id, label_id)"
                + " SELECT 200000 + seq, 2401 FROM seq_1_to_"
                + CARDS,
            "INSERT INTO taskora.card_assignee (card_id, user_id)"
                + " SELECT 200000 + seq, 1 FROM seq_1_to_"
                + CARDS,
            "INSERT INTO taskora.custom_field_value (value, card_id, field_id)"
                + " SELECT '\"acme\"', 200000 + seq, 2301 FROM seq_1_to_"
                + CARDS));
  }

  private Copy copy(HttpClient client) throws IOException, InterruptedException {
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://localhost:" + port + "/api/boards/" + T2Fixture.BOARD + "/snapshot"))
            .header("Authorization", "Bearer " + member())
            .timeout(Duration.ofSeconds(60))
            .build();
    long start = System.nanoTime();
    HttpResponse<byte[]> r = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    return new Copy(
        r.statusCode(),
        r.body(),
        r.headers().firstValue("ETag").orElse(""),
        Duration.ofNanos(System.nanoTime() - start));
  }

  private static int gzipped(byte[] body) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
      gzip.write(body);
    }
    return out.size();
  }

  @Test
  @DisplayName(
      "SC-MOB-034 — 2 000 cartes et 10 000 commentaires : moins de 2 s, et douze copies à la fois servies")
  void largeBoard() throws Exception {
    load();
    try (HttpClient client = HttpClient.newHttpClient()) {
      Copy first = copy(client);
      assertThat(first.status()).isEqualTo(200);
      JsonNode cards = T2ApiTestBase.JSON.readTree(first.body()).get("cards");
      assertThat(cards).hasSize(CARDS);
      int comments = 0;
      for (JsonNode card : cards) {
        comments += card.get("comments").size();
      }
      assertThat(comments).isEqualTo(COMMENTS);

      List<Duration> alone =
          IntStream.range(0, 9)
              .mapToObj(i -> {
                try {
                  return copy(client).time();
                } catch (IOException e) {
                  throw new java.io.UncheckedIOException(e);
                } catch (InterruptedException e) {
                  throw new IllegalStateException(e);
                }
              })
              .sorted()
              .toList();

      long start = System.nanoTime();
      List<Copy> together =
          Together.run(Collections.nCopies(AT_ONCE, (Callable<Copy>) () -> copy(client)));
      Duration all = Duration.ofNanos(System.nanoTime() - start);

      IO.println(
          String.format(
              Locale.ROOT,
              "SC-MOB-034 mesure : %d octets, %d en gzip ; première %d ms, médiane %d ms, pire %d ms ;"
                  + " %d à la fois en %d ms",
              first.body().length,
              gzipped(first.body()),
              first.time().toMillis(),
              alone.get(4).toMillis(),
              alone.getLast().toMillis(),
              AT_ONCE,
              all.toMillis()));

      assertThat(alone.get(4)).as("durée médiane").isLessThan(TARGET);
      assertThat(together)
          .allSatisfy(c -> {
            assertThat(c.status()).isEqualTo(200);
            assertThat(c.etag()).isEqualTo(first.etag());
          });
    }
  }

  @Test
  @DisplayName(
      "SC-MOB-034 — douze copies à la fois d'un tableau proche de la taille permise : toutes servies")
  void nearTheSizeLimit() throws Exception {
    // Un seul caractère hors Latin-1 double la chaîne en mémoire ; chaque guillemet double le JSON.
    fillComments("CONCAT('œ', REPEAT('a\"', 25000))", 600);
    try (HttpClient client = HttpClient.newHttpClient()) {
      long start = System.nanoTime();
      List<Integer> sizes =
          Together.run(
              Collections.nCopies(
                  AT_ONCE,
                  (Callable<Integer>)
                      () -> {
                        Copy c = copy(client);
                        assertThat(c.status()).isEqualTo(200);
                        return c.body().length;
                      }));
      IO.println(
          String.format(
              Locale.ROOT,
              "SC-MOB-034 mesure : %d copies à la fois de %d octets en %d ms, tas maximal %d Mio",
              AT_ONCE,
              sizes.getFirst(),
              Duration.ofNanos(System.nanoTime() - start).toMillis(),
              Runtime.getRuntime().maxMemory() >> 20));
      assertThat(sizes).allMatch(size -> size > 40_000_000);
    }
  }

  @Test
  @DisplayName(
      "SC-MOB-034 — textes que le JSON multiplie par six : 422 avant de remplir la mémoire, place rendue")
  void escapedTextIsBoundedToo() throws Exception {
    fillComments("REPEAT(CHAR(1), 50000)", 300);
    try (HttpClient client = HttpClient.newHttpClient()) {
      for (int i = 0; i < 3; i++) {
        Copy refused = copy(client);
        assertThat(refused.status()).isEqualTo(422);
        assertThat(refused.etag()).isEmpty();
      }
      BoardDatabase.rootExecute("DELETE FROM taskora.comment WHERE card_id = 3001");
      assertThat(copy(client).status()).isEqualTo(200);
    }
  }

  private static void fillComments(String content, int rows) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.comment (content, created_at, card_id, author_id, external_author)"
            + " SELECT "
            + content
            + ", '2026-11-03 10:00:00', 3001, 1, NULL FROM seq_1_to_"
            + rows);
  }
}
