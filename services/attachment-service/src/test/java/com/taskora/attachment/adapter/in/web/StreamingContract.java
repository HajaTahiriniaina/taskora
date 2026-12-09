package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1WebTestBase;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-ATTACH-040 (critique) — {@code /content} en flux avec un fichier de 100 Mio ({@code
 * @Tag("volume")}) : empreinte sha256 identique, mémoire (tas ancien) bornée, 20 téléchargements
 * simultanés, coupure du client (flux abandonné, aucune ligne {@code ERROR}, threads et connexions
 * revenus à leur niveau).
 */
@Tag("volume")
@ExtendWith(OutputCaptureExtension.class)
abstract class StreamingContract extends T1WebTestBase {
  private static final long SIZE = 100L * 1024 * 1024;
  private static final long BOUND = 32L * 1024 * 1024;
  private static Path big;
  private static String expected;
  private static int attachmentId;
  private static int seq = 9850;

  protected abstract T1Data.Store store();

  private synchronized int attachment() throws Exception {
    if (attachmentId == 0) {
      if (big == null) {
        big = Files.createTempFile("att-stream-", ".bin");
        byte[] block = T1Data.pattern(1024 * 1024);
        try (RandomAccessFile f = new RandomAccessFile(big.toFile(), "rw")) {
          for (int i = 0; i < 100; i++) {
            block[0] = (byte) i;
            f.write(block);
          }
        }
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (var in = Files.newInputStream(big)) {
          byte[] buf = new byte[64 * 1024];
          int n;
          while ((n = in.read(buf)) > 0) {
            sha.update(buf, 0, n);
          }
        }
        expected = HexFormat.of().formatHex(sha.digest());
      }
      String key = T1Data.key("gros.bin");
      attachmentId = ++seq;
      T1Data.attachment(attachmentId, 9501, "gros.bin", key, SIZE);
      store().putFile(key, big);
    }
    return attachmentId;
  }

  @AfterAll
  static void clean() throws IOException {
    if (big != null) {
      Files.deleteIfExists(big);
      big = null;
      attachmentId = 0;
    }
  }

  private static long oldGenUsed() {
    long sum = 0;
    for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
      if (p.getType() == MemoryType.HEAP && (p.getName().contains("Old") || p.getName().contains("Tenured"))) {
        sum += p.getUsage().getUsed();
      }
    }
    return sum;
  }

  private String auth() {
    return "Authorization: Bearer " + T1Data.token(T1Data.ALICE);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-040 — 100 Mio : 200, Content-Length exact, empreinte sha256 identique, tas ancien"
          + " borné à 32 Mio au-dessus du niveau initial (aucune copie complète en mémoire)")
  void hundredMib() throws Exception {
    int id = attachment();
    System.gc();
    long base = oldGenUsed();
    AtomicLong peak = new AtomicLong(base);
    AtomicBoolean stop = new AtomicBoolean();
    Thread sampler =
        Thread.ofPlatform()
            .daemon()
            .start(
                () -> {
                  while (!stop.get()) {
                    peak.accumulateAndGet(oldGenUsed(), Math::max);
                    Thread.onSpinWait();
                  }
                });
    RawHttp.Streamed s;
    try {
      s = RawHttp.stream(port, "GET", content(id), 0, auth());
    } finally {
      stop.set(true);
      sampler.join();
    }
    assertThat(s.status()).isEqualTo(200);
    assertThat(s.header("Content-Length")).isEqualTo(String.valueOf(SIZE));
    assertThat(s.bytes()).isEqualTo(SIZE);
    assertThat(s.complete()).isTrue();
    assertThat(s.sha256()).isEqualTo(expected);
    assertThat(peak.get() - base).as("croissance du tas ancien").isLessThan(BOUND);
  }

  @Test
  @DisplayName("SC-ATTACH-040 — 20 téléchargements simultanés de 100 Mio : tous complets, empreintes identiques")
  void twentyConcurrent() throws Exception {
    int id = attachment();
    try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
      List<Future<RawHttp.Streamed>> all = new ArrayList<>();
      for (int i = 0; i < 20; i++) {
        all.add(pool.submit(() -> RawHttp.stream(port, "GET", content(id), 0, auth())));
      }
      for (Future<RawHttp.Streamed> f : all) {
        RawHttp.Streamed s = f.get();
        assertThat(s.status()).isEqualTo(200);
        assertThat(s.complete()).isTrue();
        assertThat(s.bytes()).isEqualTo(SIZE);
        assertThat(s.sha256()).isEqualTo(expected);
      }
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-040 — coupure du client après 1 Mio : flux abandonné, aucune ligne ERROR, nombre de"
          + " threads revenu au niveau initial, service sain ensuite")
  void clientCut(CapturedOutput output) throws Exception {
    int id = attachment();
    int threadsBefore = Thread.activeCount();
    for (int i = 0; i < 5; i++) {
      RawHttp.Streamed s = RawHttp.stream(port, "GET", content(id), 1024 * 1024, auth());
      assertThat(s.status()).isEqualTo(200);
      assertThat(s.complete()).isFalse();
    }
    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .untilAsserted(() -> assertThat(Thread.activeCount()).isLessThanOrEqualTo(threadsBefore + 2));
    assertThat(output.getAll()).doesNotContain(" ERROR ");
    RawHttp.Streamed again = RawHttp.stream(port, "GET", content(id), 0, auth());
    assertThat(again.complete()).isTrue();
    assertThat(again.sha256()).isEqualTo(expected);
  }
}
