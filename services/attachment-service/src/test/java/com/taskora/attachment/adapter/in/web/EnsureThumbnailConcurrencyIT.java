package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T4Data;
import com.taskora.attachment.support.T4Data.Pic;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4Thumbnails;
import com.taskora.attachment.support.T4WebTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-065 — concurrence et pannes, décodeur retenu par un signal. */
@Import(T4Thumbnails.class)
class EnsureThumbnailConcurrencyIT extends T4WebTestBase {
  private static final String NULL_KEY = "{\"thumbKey\":null}";
  private static final String[] READS = {"read", "openStream", "download"};

  private final ExecutorService pool = Executors.newFixedThreadPool(6);
  private final List<CompletableFuture<Resp>> pending = new ArrayList<>();

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @BeforeEach
  void resetGenerator() {
    T4Thumbnails.reset();
  }

  @AfterEach
  void drain() {
    T4Thumbnails.release(1000);
    pending.forEach(f -> f.handle((r, e) -> null).orTimeout(30, TimeUnit.SECONDS).join());
    pool.shutdownNow();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private Pic fresh() {
    return T4Data.png(storage().store());
  }

  private CompletableFuture<Resp> async(Pic pic) {
    CompletableFuture<Resp> f = CompletableFuture.supplyAsync(() -> ensure(pic.id()), pool);
    pending.add(f);
    return f;
  }

  private static void awaitDecoding(int n, CompletableFuture<Resp> call) {
    await().atMost(Duration.ofSeconds(20)).until(() -> T4Thumbnails.calls() >= n || call.isDone());
    assertThat(T4Thumbnails.calls())
        .as(call.isDone() ? "réponse reçue avant le décodage : " + call.join().text() : "")
        .isGreaterThanOrEqualTo(n);
  }

  private static Resp done(CompletableFuture<Resp> call) {
    return call.orTimeout(30, TimeUnit.SECONDS).join();
  }

  private Set<String> created(Set<String> before) {
    Set<String> out = new TreeSet<>(storage().keys());
    out.removeAll(before);
    return out;
  }

  private String assertGenerated(Resp r, Pic pic) {
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.json().get("thumbKey").isNull()).as("corps %s", r.text()).isFalse();
    String key = r.json().get("thumbKey").asString();
    assertThat(T4Data.thumbKey(pic.id())).isEqualTo(key);
    return key;
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 deux appels sur la même image : une seule thumb_key, la même dans les deux réponses, objet perdant supprimé")
  void sameImageTwice() {
    Pic pic = fresh();
    Set<String> before = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    T4Thumbnails.hold();
    CompletableFuture<Resp> a = async(pic);
    awaitDecoding(1, a);
    CompletableFuture<Resp> b = async(pic);
    awaitDecoding(2, b);
    T4Thumbnails.release(2);
    Resp ra = done(a);
    Resp rb = done(b);
    String key = assertGenerated(ra, pic);
    assertThat(rb.status()).isEqualTo(200);
    assertThat(rb.body()).isEqualTo(ra.body());
    assertThat(created(before)).containsExactly(key);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 trois images, décodeur lent : au plus 2 à la fois, le troisième reçoit null après 3 s sans toucher au stockage")
  void thirdGetsNullAfterThreeSeconds() {
    Pic one = fresh();
    Pic two = fresh();
    Pic three = fresh();
    T4Thumbnails.hold();
    CompletableFuture<Resp> a = async(one);
    awaitDecoding(1, a);
    CompletableFuture<Resp> b = async(two);
    awaitDecoding(2, b);
    T4Storage.reset();
    long start = System.nanoTime();
    Resp r = ensure(three.id());
    Duration waited = Duration.ofNanos(System.nanoTime() - start);
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.text()).isEqualTo(NULL_KEY);
    assertThat(waited).isBetween(Duration.ofMillis(2800), Duration.ofSeconds(8));
    assertThat(T4Thumbnails.calls()).isEqualTo(2);
    assertThat(T4Storage.calls()).as("places prises avant la copie de l'original").isEmpty();
    assertThat(T4Data.thumbKey(three.id())).isNull();
    T4Thumbnails.release(2);
    assertGenerated(done(a), one);
    assertGenerated(done(b), two);
    T4Thumbnails.release(1);
    assertGenerated(ensure(three.id()), three);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 le troisième appel obtient la place libérée avant 3 s ; une clé connue répond sans attendre")
  void thirdWaitsForASlot() {
    Pic one = fresh();
    Pic two = fresh();
    Pic three = fresh();
    String known = T1Data.key("thumb.webp");
    Pic ready = T4Data.row(T2Data.CARD, T1Data.key("p.png"), "image/png", known);
    T4Thumbnails.hold();
    CompletableFuture<Resp> a = async(one);
    awaitDecoding(1, a);
    CompletableFuture<Resp> b = async(two);
    awaitDecoding(2, b);
    Resp immediate = ensure(ready.id());
    assertThat(immediate.status()).isEqualTo(200);
    assertThat(immediate.json().get("thumbKey").asString()).isEqualTo(known);
    CompletableFuture<Resp> c = async(three);
    await()
        .during(Duration.ofMillis(800))
        .atMost(Duration.ofSeconds(2))
        .until(() -> T4Thumbnails.calls() == 2 && !c.isDone());
    T4Thumbnails.release(1);
    awaitDecoding(3, c);
    T4Thumbnails.release(2);
    assertGenerated(done(a), one);
    assertGenerated(done(b), two);
    assertGenerated(done(c), three);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 une autre miniature est posée pendant le décodage : sa clé est rendue, la nôtre est supprimée (DV-28)")
  void anotherKeyWins() {
    Pic pic = fresh();
    Set<String> before = storage().keys();
    T4Thumbnails.hold();
    CompletableFuture<Resp> call = async(pic);
    awaitDecoding(1, call);
    String winner = T1Data.key("thumb.webp");
    AttachmentDatabase.rootExecute(
        List.of(
            "UPDATE taskora.attachment SET thumb_key = '" + winner + "' WHERE id = " + pic.id()));
    T4Thumbnails.release(1);
    assertThat(assertGenerated(done(call), pic)).isEqualTo(winner);
    assertThat(storage().keys()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 ligne supprimée pendant le décodage : 404, objet supprimé, fichiers temporaires rendus")
  void rowDeletedDuringDecoding() {
    Pic pic = fresh();
    Set<String> before = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    T4Thumbnails.hold();
    CompletableFuture<Resp> call = async(pic);
    awaitDecoding(1, call);
    AttachmentDatabase.rootExecute(
        List.of("DELETE FROM taskora.attachment WHERE id = " + pic.id()));
    T4Thumbnails.release(1);
    assertJsonError(done(call), 404, NOT_FOUND);
    assertThat(storage().keys()).isEqualTo(before);
    assertThat(T2Data.row(pic.id())).isNull();
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
  }

  private void assertNull(Pic pic) {
    Resp r = ensure(pic.id());
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.text()).isEqualTo(NULL_KEY);
    assertThat(T4Data.thumbKey(pic.id())).isNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 stockage en panne à la lecture puis à l'écriture, décodage en échec : 200 null, fichiers et places toujours rendus")
  void storageAndDecodingFailures() {
    Pic pic = fresh();
    Set<String> before = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    for (int i = 0; i < 3; i++) {
      T4Storage.failing(READS);
      assertNull(pic);
      T4Storage.failing("put");
      assertNull(pic);
      T4Storage.failing();
      T4Thumbnails.failing(true);
      assertNull(pic);
      T4Thumbnails.failing(false);
      T4Thumbnails.probe(() -> {
        throw new IllegalStateException("décodeur en panne");
      });
      assertNull(pic);
      T4Thumbnails.probe(() -> {});
    }
    assertThat(storage().keys()).isEqualTo(before);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
    assertGenerated(ensure(pic.id()), pic);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 base en panne à la mise à jour : 500, ligne inchangée, puis rejeu réussi")
  void databaseFailure() {
    Pic pic = fresh();
    Set<String> tmp = T3Data.temporaryFiles();
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER taskora.att_t4_thumb_fail BEFORE UPDATE ON taskora.attachment FOR EACH"
                + " ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'echec-de-test'"));
    try {
      for (int i = 0; i < 3; i++) {
        assertJsonError(ensure(pic.id()), 500, INTERNAL);
      }
      assertThat(T4Data.thumbKey(pic.id())).isNull();
      assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
    } finally {
      AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.att_t4_thumb_fail"));
    }
    assertGenerated(ensure(pic.id()), pic);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-065 aucune connexion JDBC tenue pendant la lecture, le décodage ni l'écriture")
  void noConnectionHeld() {
    Pic pic = fresh();
    Map<String, Integer> active = new ConcurrentHashMap<>();
    T4Storage.probe(method -> active.merge(method, activeConnections(), Math::max));
    T4Thumbnails.probe(() -> active.merge("decode", activeConnections(), Math::max));
    assertGenerated(ensure(pic.id()), pic);
    assertThat(active).containsKeys("decode", "put");
    assertThat(active.keySet()).containsAnyOf(READS);
    assertThat(active.values()).as("connexions actives %s", active).containsOnly(0);
  }
}
