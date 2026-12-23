package com.taskora.attachment.compat;

import static com.taskora.attachment.compat.AttachmentCompatStack.ATTACHMENT;
import static com.taskora.attachment.compat.AttachmentCompatStack.SYMFONY;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.compat.AttachmentCompatStack.Account;
import io.restassured.response.Response;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-069 (critique) — un message {@code release} livré à un amont puis rejoué à l'autre est
 * sans effet nuisible (A-ATT-26, ordre de travail §2.3) : chacun a sa table de reçus, un objet
 * absent est un succès.
 */
@Tag("compat")
class ReleaseCrossReplayCompatTest {
  private static Account alice;

  @BeforeAll
  static void account() {
    alice = T4Compat.register("rejeu");
  }

  private static List<String> objects(int count) {
    List<String> keys =
        IntStream.range(0, count)
            .mapToObj(i ->
                T4Compat.upload(
                        alice, "t4-compat-rejeu" + i + ".pdf", T3Compat.corpus("pdf-minimal.pdf"))
                    .key())
            .toList();
    T4Compat.assertPresent(keys);
    return keys;
  }

  private static int receipts(String schema, String event) {
    return Integer.parseInt(
        T4Compat.sql(
            "SELECT COUNT(*) FROM "
                + schema
                + ".internal_event_receipt WHERE event_id = '"
                + event
                + "'"));
  }

  private static void assertOneReceiptEach(String event, int symfony, int attachment) {
    assertThat(receipts("taskora", event)).as("reçu de Symfony").isEqualTo(symfony);
    assertThat(receipts("attachment", event)).as("reçu d'attachment-service").isEqualTo(attachment);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 Symfony a tout supprimé, réponse perdue, rejeu vers attachment-service : 200,"
          + " objets absents = succès")
  void symfonyThenAttachment() {
    List<String> keys = objects(3);
    String event = UUID.randomUUID().toString();
    T4Compat.assertCounts("Symfony", T4Compat.release(SYMFONY, event, keys), 3, 0);
    T4Compat.assertGone("Symfony", keys);
    T4Compat.assertCounts("rejeu", T4Compat.release(ATTACHMENT, event, keys), 3, 0);
    T4Compat.assertGone("rejeu", keys);
    assertOneReceiptEach(event, 1, 1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 attachment-service a tout supprimé, réponse perdue, rejeu vers Symfony : 200")
  void attachmentThenSymfony() {
    List<String> keys = objects(3);
    String event = UUID.randomUUID().toString();
    T4Compat.assertCounts("attachment", T4Compat.release(ATTACHMENT, event, keys), 3, 0);
    T4Compat.assertGone("attachment", keys);
    T4Compat.assertCounts("rejeu", T4Compat.release(SYMFONY, event, keys), 3, 0);
    assertOneReceiptEach(event, 1, 1);
  }

  static Stream<String> upstreams() {
    return T4Compat.upstreams().stream();
  }

  @ParameterizedTest(name = "rejeu vers {0}")
  @MethodSource("upstreams")
  @DisplayName(
      "SC-ATTACH-069 suppression partielle sans reçu par un amont, puis message rejoué : l'autre"
          + " supprime le reste, 200")
  void partialThenReplayed(String base) {
    List<String> keys = objects(4);
    // État laissé par une livraison en échec : une partie des objets supprimée, aucun reçu.
    T4Compat.delete(keys.getFirst());
    T4Compat.delete(keys.get(2));
    String event = UUID.randomUUID().toString();
    T4Compat.assertCounts(base, T4Compat.release(base, event, keys), 4, 0);
    T4Compat.assertGone(base, keys);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("upstreams")
  @DisplayName(
      "SC-ATTACH-069 même eventId rejoué sur le même amont (casse différente) : {0, 0}, aucun appel"
          + " au stockage")
  void replayOnSameUpstream(String base) {
    String event = UUID.randomUUID().toString();
    T4Compat.assertCounts(base, T4Compat.release(base, event, objects(1)), 1, 0);
    List<String> untouched = objects(1);
    T4Compat.assertCounts(
        base, T4Compat.release(base, event.toUpperCase(Locale.ROOT), untouched), 0, 0);
    T4Compat.assertPresent(untouched);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-069 deux livraisons simultanées, une par amont : deux 200, objets supprimés, un"
          + " reçu par service au plus")
  void simultaneous() {
    List<String> keys = objects(10);
    String event = UUID.randomUUID().toString();
    CompletableFuture<Response> symfony =
        CompletableFuture.supplyAsync(() -> T4Compat.release(SYMFONY, event, keys));
    CompletableFuture<Response> attachment =
        CompletableFuture.supplyAsync(() -> T4Compat.release(ATTACHMENT, event, keys));
    for (Response r : List.of(symfony.join(), attachment.join())) {
      T4Compat.assertCounts("simultané", r, 10, 0);
    }
    T4Compat.assertGone("simultané", keys);
    assertOneReceiptEach(event, 1, 1);
  }
}
