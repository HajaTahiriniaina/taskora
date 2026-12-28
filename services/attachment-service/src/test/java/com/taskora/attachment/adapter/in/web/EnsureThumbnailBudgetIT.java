package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.application.port.out.ThumbnailGeneratorPort;
import com.taskora.attachment.domain.model.ThumbnailPlan;
import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T4Data;
import com.taskora.attachment.support.T4Data.Pic;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A-ATT-27 point 3 (mineur 1 de T4) : un seul budget d'attente de 3 s pour l'appel interne, avec le
 * vrai générateur WebP du contexte.
 *
 * <p>Les deux décodeurs partagés sont occupés par deux décodages de tubes nommés : l'ouverture en
 * écriture ne rend la main que lorsque le décodeur a ouvert le tube, et sa lecture reste bloquée
 * tant que cette écriture n'est pas fermée.
 *
 * <p>Original lent (décision de Paul du 28/12/2026) : un téléchargement plus long que le budget est
 * simulé par la sonde du stockage, appelée avant le vrai {@code download}.
 */
class EnsureThumbnailBudgetIT extends T4WebTestBase {
  private static final String NULL_KEY = "{\"thumbKey\":null}";
  private static final int DECODERS = 2;

  @Autowired private ThumbnailGeneratorPort generator;
  @TempDir Path pipes;

  private final ExecutorService pool = Executors.newCachedThreadPool();
  private final List<Path> fifos = new ArrayList<>();
  private final List<OutputStream> writers = new ArrayList<>();
  private final List<Future<?>> decodings = new ArrayList<>();
  private final List<CompletableFuture<Resp>> pending = new ArrayList<>();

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

  @AfterEach
  void drain() throws Exception {
    try {
      freeDecoders();
      for (CompletableFuture<Resp> call : pending) {
        call.handle((r, e) -> null).get(60, TimeUnit.SECONDS);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  private void occupyDecoders() throws Exception {
    for (int i = 0; i < DECODERS; i++) {
      Path fifo = pipes.resolve("decodeur-" + i);
      Process mkfifo = new ProcessBuilder("mkfifo", fifo.toString()).inheritIO().start();
      assertThat(mkfifo.waitFor()).as("mkfifo").isZero();
      fifos.add(fifo);
      decodings.add(pool.submit(() -> generator.generate(fifo, new ThumbnailPlan(8, 8, 1))));
      writers.add(
          pool.submit(() -> Files.newOutputStream(fifo, StandardOpenOption.WRITE))
              .get(10, TimeUnit.SECONDS));
    }
    assertThat(decodings).as("décodeurs occupés").noneMatch(Future::isDone);
  }

  /** Ferme les écritures ; un tube jamais ouvert par un décodeur est débloqué de la même façon. */
  private void freeDecoders() throws Exception {
    List<RandomAccessFile> unblock = new ArrayList<>();
    for (Path fifo : fifos) {
      unblock.add(new RandomAccessFile(fifo.toFile(), "rw"));
    }
    for (OutputStream writer : writers) {
      writer.close();
    }
    for (RandomAccessFile file : unblock) {
      file.close();
    }
    for (Future<?> decoding : decodings) {
      decoding.get(30, TimeUnit.SECONDS);
    }
    fifos.clear();
    writers.clear();
    decodings.clear();
  }

  private Pic fresh() {
    return T4Data.png(storage().store());
  }

  private CompletableFuture<Resp> async(Pic pic) {
    CompletableFuture<Resp> call = CompletableFuture.supplyAsync(() -> ensure(pic.id()), pool);
    pending.add(call);
    return call;
  }

  /** Premier appel du contexte hors mesure (chargement des classes, base). */
  private void warmUp() {
    Pic pic = fresh();
    assertThat(ensure(pic.id()).status()).isEqualTo(200);
    assertThat(T4Data.thumbKey(pic.id())).isNotNull();
  }

  private static boolean answeredWithinFourSeconds(CompletableFuture<?> call)
      throws InterruptedException, ExecutionException {
    try {
      call.get(4, TimeUnit.SECONDS);
      return true;
    } catch (TimeoutException e) {
      return false;
    }
  }

  /**
   * Latence simulée de 3,5 s sur le téléchargement de l'original, au-delà du budget de 3 s : le
   * temps est l'objet du test.
   *
   * @return instant de fin de la latence ({@code System.nanoTime}), 0 tant qu'elle n'a pas eu lieu
   */
  private static AtomicLong slowDownload() {
    AtomicLong end = new AtomicLong();
    T4Storage.probe(method -> {
      if ("download".equals(method)) {
        try {
          new CountDownLatch(1).await(3500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
        end.set(System.nanoTime());
      }
    });
    return end;
  }

  private static void assertNullKey(Resp r) {
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.text()).isEqualTo(NULL_KEY);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 décodeurs occupés : null en moins de 4 s, sans écriture, puis rejeu"
          + " réussi")
  void busyDecodersAnswerNullWithinTheBudget() throws Exception {
    warmUp();
    Pic pic = fresh();
    Map<String, Object> row = T2Data.row(pic.id());
    Set<String> before = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    occupyDecoders();
    T4Storage.reset();

    CompletableFuture<Resp> call = async(pic);

    assertThat(answeredWithinFourSeconds(call)).as("réponse en moins de 4 s").isTrue();
    assertNullKey(call.join());
    assertThat(T4Storage.calls()).extracting(T4Storage.Call::method).doesNotContain("put");
    assertThat(T2Data.row(pic.id())).isEqualTo(row);
    assertThat(storage().keys()).isEqualTo(before);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);

    freeDecoders();
    Resp after = ensure(pic.id());
    assertThat(after.status()).as("corps %s", after.text()).isEqualTo(200);
    assertThat(after.json().get("thumbKey").isNull()).as("corps %s", after.text()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 trois appels simultanés, décodeurs occupés : les trois répondent en"
          + " moins de 4 s")
  void threeSimultaneousCallsShareTheBudget() throws Exception {
    warmUp();
    List<Pic> pics = List.of(fresh(), fresh(), fresh());
    occupyDecoders();

    List<CompletableFuture<Resp>> calls = pics.stream().map(this::async).toList();

    assertThat(
            answeredWithinFourSeconds(
                CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new))))
        .as("les trois réponses en moins de 4 s")
        .isTrue();
    calls.forEach(c -> assertNullKey(c.join()));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 lecture lente puis décodeurs occupés : un seul budget, réponse en"
          + " moins de 4 s")
  void slowReadConsumesTheSameBudget() throws Exception {
    warmUp();
    Pic pic = fresh();
    occupyDecoders();
    // Latence simulée de 2 s sur le premier accès à l'original : le temps est l'objet du test.
    AtomicBoolean delayed = new AtomicBoolean();
    T4Storage.probe(method -> {
      if (!"put".equals(method) && delayed.compareAndSet(false, true)) {
        try {
          new CountDownLatch(1).await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
    });

    CompletableFuture<Resp> call = async(pic);

    assertThat(answeredWithinFourSeconds(call)).as("réponse en moins de 4 s").isTrue();
    assertNullKey(call.join());
    assertThat(delayed).isTrue();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 témoin : un envoi d'image attend un décodeur plus de 3 s et obtient sa"
          + " miniature")
  void uploadStillWaitsForADecoder() throws Exception {
    occupyDecoders();
    CompletableFuture<Resp> upload =
        CompletableFuture.supplyAsync(
            () ->
                postFile(
                    T2Data.ALICE, T2Data.CARD, "envoi.png", "image/png", T2Images.png(1200, 900)),
            pool);
    pending.add(upload);

    assertThat(answeredWithinFourSeconds(upload)).as("envoi encore en attente après 4 s").isFalse();
    freeDecoders();

    Resp r = upload.get(30, TimeUnit.SECONDS);
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(201);
    assertThat(r.json().get("thumbUrl").isNull()).as("corps %s", r.text()).isFalse();
    // L'envoi prend un identifiant automatique dans la plage que T4Data attribue : ligne retirée.
    AttachmentDatabase.rootExecute(
        List.of("DELETE FROM taskora.attachment WHERE id = " + r.json().get("id").asInt()));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 original à lecture lente, décodeurs libres : miniature rendue et"
          + " écrite, puis rendue sans accès au stockage")
  void slowDownloadStillGetsItsThumbnailWhenADecoderIsFree() throws Exception {
    warmUp();
    Pic pic = fresh();
    Set<String> tmp = T3Data.temporaryFiles();
    T4Storage.reset();
    AtomicLong downloaded = slowDownload();

    Resp first = async(pic).get(30, TimeUnit.SECONDS);

    assertThat(downloaded).as("téléchargement lent joué").doesNotHaveValue(0);
    assertThat(first.status()).as("corps %s", first.text()).isEqualTo(200);
    assertThat(first.json().get("thumbKey").isNull()).as("corps %s", first.text()).isFalse();
    String key = first.json().get("thumbKey").asString();
    assertThat(T4Data.thumbKey(pic.id())).isEqualTo(key);
    assertThat(storage().keys()).contains(key);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);

    T4Storage.reset();
    Resp second = ensure(pic.id());

    assertThat(second.status()).as("corps %s", second.text()).isEqualTo(200);
    assertThat(second.json().get("thumbKey").asString()).isEqualTo(key);
    assertThat(T4Storage.calls()).as("aucun accès au stockage").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 A-ATT-27 original à lecture lente, décodeurs occupés : null sans attente après"
          + " le téléchargement, sans écriture")
  void slowDownloadWithBusyDecodersAnswersNullWithoutWaiting() throws Exception {
    warmUp();
    Pic pic = fresh();
    Map<String, Object> row = T2Data.row(pic.id());
    Set<String> before = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    occupyDecoders();
    T4Storage.reset();
    AtomicLong downloaded = slowDownload();
    AtomicLong answered = new AtomicLong();

    Resp r =
        async(pic)
            .whenComplete((response, error) -> answered.set(System.nanoTime()))
            .get(30, TimeUnit.SECONDS);

    assertNullKey(r);
    assertThat(downloaded).as("téléchargement lent joué").doesNotHaveValue(0);
    // Borne large : elle n'écarte que la reprise d'une attente (3 s ou 30 s).
    assertThat(Duration.ofNanos(answered.get() - downloaded.get()))
        .as("temps entre la fin du téléchargement et la réponse")
        .isLessThan(Duration.ofMillis(2500));
    assertThat(T4Storage.calls()).extracting(T4Storage.Call::method).doesNotContain("put");
    assertThat(T2Data.row(pic.id())).isEqualTo(row);
    assertThat(storage().keys()).isEqualTo(before);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
  }
}
