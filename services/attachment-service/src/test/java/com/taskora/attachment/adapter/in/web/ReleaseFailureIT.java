package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-063 — pannes, rejeu et livraisons simultanées. */
@ExtendWith(OutputCaptureExtension.class)
class ReleaseFailureIT extends T4WebTestBase {
  private static final byte[] BYTES = "objet".getBytes(StandardCharsets.US_ASCII);

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private String stored() {
    String key = T1Data.key("o.pdf");
    storage().store().put(key, BYTES);
    return key;
  }

  private void assertReplaySucceeds(String eventId, List<String> keys) {
    T4Storage.reset();
    assertReleased(release(eventId, keys), keys.size(), 0);
    keys.forEach(k -> assertThat(storage().exists(k)).as(k).isFalse());
    assertThat(receipts(eventId)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-063 erreur ou délai du stockage : 500 sans reçu ; rejeu après levée → 200 et objets absents")
  void storageFailure() {
    List<String> keys = List.of(stored(), stored());
    String eventId = newEventId();
    T4Storage.failing("delete", "deleteMany");

    assertJsonError(release(eventId, keys), 500, INTERNAL);
    assertThat(receipts(eventId)).isZero();
    assertJsonError(release(eventId, keys), 500, INTERNAL);
    assertThat(receipts(eventId)).isZero();

    assertReplaySucceeds(eventId, keys);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-063 fichier local non supprimable parmi d'autres : les autres sont supprimés, 500 sans reçu, puis rejeu 200 (DV-30)")
  void localFileNotDeletable() throws IOException {
    String blocked = T1Data.key("bloque.pdf");
    Path directory = storage().localPath(blocked);
    Files.createDirectories(directory);
    Path child = Files.writeString(directory.resolve("contenu"), "x");
    String first = stored();
    String last = stored();
    List<String> keys = List.of(first, blocked, last);
    String eventId = newEventId();
    try {
      assertJsonError(release(eventId, keys), 500, INTERNAL);
      assertThat(storage().exists(first)).isFalse();
      assertThat(storage().exists(last)).as("clé après le fichier en échec").isFalse();
      assertThat(receipts(eventId)).isZero();
    } finally {
      Files.deleteIfExists(child);
      Files.deleteIfExists(directory);
    }
    storage().store().put(blocked, BYTES);
    assertReplaySucceeds(eventId, keys);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-063 base en panne au moment du reçu : 500 sans reçu, objets supprimés ; rejeu 200")
  void receiptWriteFails() {
    List<String> keys = List.of(stored());
    String eventId = newEventId();
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER attachment.att_t4_receipt_fail BEFORE INSERT ON"
                + " attachment.internal_event_receipt FOR EACH ROW SIGNAL SQLSTATE '45000' SET"
                + " MESSAGE_TEXT = 'echec-de-test'"));
    try {
      assertJsonError(release(eventId, keys), 500, INTERNAL);
      assertThat(storage().exists(keys.getFirst())).isFalse();
      assertThat(receipts(eventId)).isZero();
    } finally {
      AttachmentDatabase.rootExecute(
          List.of("DROP TRIGGER IF EXISTS attachment.att_t4_receipt_fail"));
    }
    assertReplaySucceeds(eventId, keys);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-063 aucune connexion JDBC tenue pendant la suppression, et aucun reçu avant qu'elle soit finie")
  void noConnectionNorReceiptDuringDeletion() {
    List<String> keys = List.of(stored(), stored());
    String eventId = newEventId();
    Map<String, Long> seen = new ConcurrentHashMap<>();
    T4Storage.probe(method -> {
      seen.merge("connexions", (long) activeConnections(), Math::max);
      seen.merge("recus", receipts(eventId), Math::max);
    });
    assertReleased(release(eventId, keys), 2, 0);
    assertThat(seen).containsEntry("connexions", 0L).containsEntry("recus", 0L);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-063 deux livraisons simultanées du même eventId : deux 200, un reçu, aucun ERROR")
  void simultaneousDeliveries(CapturedOutput output) throws Exception {
    List<String> keys = List.of(stored(), stored());
    String eventId = newEventId();
    CyclicBarrier both = new CyclicBarrier(2);
    T4Storage.probe(method -> {
      try {
        both.await(5, TimeUnit.SECONDS);
      } catch (BrokenBarrierException | TimeoutException e) {
        // Une implémentation qui sérialise les livraisons reste admise.
      } catch (InterruptedException e) {
        throw new UncheckedIOException(new IOException(e));
      }
    });
    int offset = output.getAll().length();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      CompletableFuture<Resp> a = CompletableFuture.supplyAsync(() -> release(eventId, keys), pool);
      CompletableFuture<Resp> b = CompletableFuture.supplyAsync(() -> release(eventId, keys), pool);
      for (Resp r : List.of(a.get(60, TimeUnit.SECONDS), b.get(60, TimeUnit.SECONDS))) {
        assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
        assertThat(r.text())
            .isIn("{\"released\":2,\"skipped\":0}", "{\"released\":0,\"skipped\":0}");
      }
    } finally {
      pool.shutdownNow();
    }
    keys.forEach(k -> assertThat(storage().exists(k)).isFalse());
    assertThat(receipts(eventId)).isEqualTo(1);
    assertThat(output.getAll().substring(offset)).doesNotContain(" ERROR ");
  }
}
