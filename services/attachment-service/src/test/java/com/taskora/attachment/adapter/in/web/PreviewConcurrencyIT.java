package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1Instrumentation;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Converter;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3WebTestBase;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-057 (et le volet « deux appels simultanés » de SC-ATTACH-008) — mise à jour
 * conditionnelle (DV-25) et places de conversion (DV-26), convertisseur retenu par un signal.
 */
@Import(T3Converter.class)
class PreviewConcurrencyIT extends T3WebTestBase {
  private static final byte[] DOCX = T3Data.corpus("document.docx");
  private final ExecutorService pool = Executors.newFixedThreadPool(6);
  private final List<CompletableFuture<Resp>> pending = new ArrayList<>();

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(localDriver());
    o.put("attachment.preview.wait", () -> "3s");
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @AfterEach
  void drain() {
    T3Converter.release(1000);
    pending.forEach(f -> f.handle((r, e) -> null).orTimeout(30, TimeUnit.SECONDS).join());
    pool.shutdownNow();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private Doc fresh() {
    return T3Data.doc(storage().store(), "course.docx", DOCX);
  }

  private CompletableFuture<Resp> async(int user, Doc doc) {
    CompletableFuture<Resp> f = CompletableFuture.supplyAsync(() -> preview(user, doc.id()), pool);
    pending.add(f);
    return f;
  }

  /** Attend que {@code n} appels soient dans le convertisseur, ou qu'une requête ait fini. */
  private static void awaitConversions(int n, CompletableFuture<Resp> first) {
    await()
        .atMost(Duration.ofSeconds(20))
        .until(() -> T3Converter.calls().size() >= n || first.isDone());
    assertThat(T3Converter.calls())
        .as(first.isDone() ? "réponse reçue avant la conversion : " + first.join().text() : "")
        .hasSizeGreaterThanOrEqualTo(n);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-008 deux appels simultanés : au plus deux conversions, une seule clé retenue, deux réponses identiques, un seul PDF conservé (DV-25)")
  void twoSimultaneousCalls() {
    Doc doc = fresh();
    Set<String> before = storage().keys();
    T3Converter.hold();
    CompletableFuture<Resp> a = async(T2Data.ALICE, doc);
    awaitConversions(1, a);
    CompletableFuture<Resp> b = async(T2Data.BOB, doc);
    // La seconde requête entre en conversion (2 places) ; une implémentation qui la ferait
    // patienter autrement reste admise : « au plus deux conversions ».
    long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
    await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> T3Converter.calls().size() >= 2 || System.nanoTime() > deadline);
    T3Converter.release(2);
    Resp ra = a.orTimeout(30, TimeUnit.SECONDS).join();
    Resp rb = b.orTimeout(30, TimeUnit.SECONDS).join();
    String key = assertConverted(ra, doc);
    assertThat(rb.status()).isEqualTo(200);
    assertThat(rb.body()).isEqualTo(ra.body());
    assertThat(T3Converter.calls()).hasSizeBetween(1, 2);
    Set<String> created = new TreeSet<>(storage().keys());
    created.removeAll(before);
    assertThat(created).containsExactly(key);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-057 une autre conversion gagne pendant la nôtre : 200 avec sa clé, preview_key non écrasée, PDF perdant supprimé")
  void anotherConversionWins() {
    Doc doc = fresh();
    Set<String> before = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    T3Converter.hold();
    CompletableFuture<Resp> call = async(T2Data.ALICE, doc);
    awaitConversions(1, call);
    String winner = T1Data.key("apercu.pdf");
    T3Data.setPreviewKey(doc.id(), winner);
    T3Converter.release(1);
    Resp r = call.orTimeout(30, TimeUnit.SECONDS).join();
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.text()).isEqualTo(T3Data.body(winner));
    assertThat(T3Data.previewKey(doc.id())).isEqualTo(winner);
    assertThat(storage().keys()).isEqualTo(before);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-057 pièce jointe supprimée par DELETE pendant sa conversion : 404, PDF supprimé, aucune ligne recréée")
  void deletedDuringConversion() {
    Doc doc = fresh();
    T3Converter.hold();
    CompletableFuture<Resp> call = async(T2Data.ALICE, doc);
    awaitConversions(1, call);
    assertThat(deleteAs(T2Data.ALICE, doc.id()).status()).isEqualTo(204);
    Set<String> afterDelete = storage().keys();
    long rows = T2Data.attachmentCount();
    T3Converter.release(1);
    assertJsonError(call.orTimeout(30, TimeUnit.SECONDS).join(), 404, T3Data.NOT_FOUND);
    assertThat(T2Data.row(doc.id())).isNull();
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(storage().keys()).isEqualTo(afterDelete);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-057 troisième conversion, aucune place libérée dans le délai : 503 générique, aucun appel à Gotenberg ni au stockage")
  void thirdConversionTimesOut() {
    Doc one = fresh();
    Doc two = fresh();
    Doc three = fresh();
    T3Converter.hold();
    CompletableFuture<Resp> a = async(T2Data.ALICE, one);
    awaitConversions(1, a);
    CompletableFuture<Resp> b = async(T2Data.ALICE, two);
    awaitConversions(2, b);
    T1Instrumentation.reset();
    Resp r = preview(T2Data.ALICE, three.id());
    assertThat(r.status()).isEqualTo(503);
    assertThat(r.text()).isEqualTo(T3Data.INTERNAL);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(T3Converter.calls()).hasSize(2);
    assertThat(T1Instrumentation.storageCalls()).isEmpty();
    assertThat(T3Data.previewKey(three.id())).isNull();
    T3Converter.release(2);
    assertConverted(a.orTimeout(30, TimeUnit.SECONDS).join(), one);
    assertConverted(b.orTimeout(30, TimeUnit.SECONDS).join(), two);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-057 troisième conversion : attend une place, puis convertit dès qu'une place se libère avant le délai")
  void thirdConversionWaitsForASlot() {
    Doc one = fresh();
    Doc two = fresh();
    Doc three = fresh();
    T3Converter.hold();
    CompletableFuture<Resp> a = async(T2Data.ALICE, one);
    awaitConversions(1, a);
    CompletableFuture<Resp> b = async(T2Data.ALICE, two);
    awaitConversions(2, b);
    CompletableFuture<Resp> c = async(T2Data.ALICE, three);
    await()
        .during(Duration.ofMillis(800))
        .atMost(Duration.ofSeconds(2))
        .until(() -> T3Converter.calls().size() == 2 && !c.isDone());
    T3Converter.release(1);
    awaitConversions(3, c);
    T3Converter.release(2);
    assertConverted(a.orTimeout(30, TimeUnit.SECONDS).join(), one);
    assertConverted(b.orTimeout(30, TimeUnit.SECONDS).join(), two);
    assertConverted(c.orTimeout(30, TimeUnit.SECONDS).join(), three);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-057 places saturées : 422 et preview_key connue répondent sans attendre de place")
  void noSlotNeededFor422OrKnownKey() {
    Doc one = fresh();
    Doc two = fresh();
    Doc zip = T3Data.doc(storage().store(), "a.zip", DOCX);
    String known = T1Data.key("apercu.pdf");
    Doc ready = T3Data.row(T2Data.CARD, "pret.docx", T1Data.key("pret.docx"), known);
    T3Converter.hold();
    CompletableFuture<Resp> a = async(T2Data.ALICE, one);
    awaitConversions(1, a);
    CompletableFuture<Resp> b = async(T2Data.ALICE, two);
    awaitConversions(2, b);
    assertJsonError(preview(T2Data.ALICE, zip.id()), 422, T3Data.UNSUPPORTED);
    Resp r = preview(T2Data.ALICE, ready.id());
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.text()).isEqualTo(T3Data.body(known));
    assertThat(a).isNotDone();
    assertThat(b).isNotDone();
  }
}
