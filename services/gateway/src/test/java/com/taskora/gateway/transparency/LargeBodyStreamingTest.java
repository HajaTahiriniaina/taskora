package com.taskora.gateway.transparency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import io.netty.buffer.PooledByteBufAllocator;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-002 (corps de 100 Mio en flux) et NF-GW-3 : aucun corps n'est mis en tampon au-delà de 64
 * Kio ; un envoi ou un téléchargement de 100 Mio traverse la gateway avec une mémoire stable (± 32
 * Mio de tas). La mémoire est mesurée après ramasse-miettes pendant le transfert ; le tampon direct
 * de Netty est borné à 64 Mio pour ne pas confondre un flux avec une mise en tampon.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LargeBodyStreamingTest {
  private static final long SIZE = 100L * 1024 * 1024;
  private static final int BLOCK = 64 * 1024;
  private static final long HEAP_BUDGET = 32L * 1024 * 1024;
  private static final long DIRECT_BUDGET = 64L * 1024 * 1024;
  private static final long SAMPLING_PAUSE_MILLIS = 20;

  private static final RawUpstream UPSTREAM = new RawUpstream(LargeBodyStreamingTest::script);
  private static final GatewayFixture FIX = GatewayFixture.create(allServicesTo(UPSTREAM), "60s");

  private static Map<String, String> allServicesTo(RawUpstream upstream) {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, upstream.hostPort()));
    return m;
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @AfterAll
  static void closeUpstream() {
    UPSTREAM.close();
  }

  @LocalServerPort int port;

  /** Bloc déterministe : l'amont, le client et le contrôle calculent les mêmes octets. */
  private static void fill(byte[] block, long index) {
    for (int j = 0; j < block.length; j++) {
      block[j] = (byte) (j * 7 + index);
    }
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String expectedHash() {
    MessageDigest sha = sha256();
    byte[] block = new byte[BLOCK];
    for (long i = 0; i < SIZE / BLOCK; i++) {
      fill(block, i);
      sha.update(block);
    }
    return HexFormat.of().formatHex(sha.digest());
  }

  private static void script(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    if (request.target().startsWith("/api/cards/1/attachments")) {
      MessageDigest sha = sha256();
      byte[] buf = new byte[BLOCK];
      long total = 0;
      int n;
      while ((n = body.read(buf)) > 0) {
        sha.update(buf, 0, n);
        total += n;
      }
      String json =
          "{\"length\":"
              + total
              + ",\"sha256\":\""
              + HexFormat.of().formatHex(sha.digest())
              + "\"}";
      RawUpstream.respond(
          out,
          201,
          "Created",
          List.of("Content-Type: application/json"),
          json.getBytes(StandardCharsets.UTF_8));
    } else {
      out.write(
          ("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: "
                  + SIZE
                  + "\r\n\r\n")
              .getBytes(StandardCharsets.ISO_8859_1));
      byte[] block = new byte[BLOCK];
      for (long i = 0; i < SIZE / BLOCK; i++) {
        fill(block, i);
        out.write(block);
      }
      out.flush();
    }
  }

  /** Mesure en continu le pic de mémoire vive (tas après GC, tampons directs de Netty). */
  private static final class MemoryWatch implements AutoCloseable {
    private final long heapBaseline;
    private final long directBaseline;
    private volatile long heapPeak;
    private volatile long directPeak;
    private final CountDownLatch stop = new CountDownLatch(1);
    private final Thread thread;

    MemoryWatch() {
      heapBaseline = liveHeap();
      directBaseline = direct();
      heapPeak = heapBaseline;
      directPeak = directBaseline;
      thread =
          Thread.ofPlatform()
              .daemon()
              .start(() -> {
                do {
                  heapPeak = Math.max(heapPeak, liveHeap());
                  directPeak = Math.max(directPeak, direct());
                } while (!stopRequestedWithin(SAMPLING_PAUSE_MILLIS));
              });
    }

    /** Pause entre deux mesures : des {@code System.gc()} sans répit affament la JVM. */
    private boolean stopRequestedWithin(long millis) {
      try {
        return stop.await(millis, TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return true;
      }
    }

    private static long liveHeap() {
      System.gc();
      Runtime rt = Runtime.getRuntime();
      return rt.totalMemory() - rt.freeMemory();
    }

    private static long direct() {
      return PooledByteBufAllocator.DEFAULT.metric().usedDirectMemory();
    }

    long heapGrowth() {
      return heapPeak - heapBaseline;
    }

    long directGrowth() {
      return directPeak - directBaseline;
    }

    @Override
    public void close() {
      stop.countDown();
      try {
        thread.join();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Test
  @DisplayName(
      "SC-GW-002 / NF-GW-3 — envoi de 100 Mio (POST attachments) relayé en flux, octets identiques, mémoire stable")
  void hundredMebibyteUploadStreams() throws Exception {
    UPSTREAM.clear();
    String expected = expectedHash();
    RawHttp.Response response;
    long heapGrowth;
    long directGrowth;
    MemoryWatch watch = new MemoryWatch();
    try (watch;
        Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(120_000);
      OutputStream out = socket.getOutputStream();
      out.write(
          RawHttp.head(
              "POST",
              "/api/cards/1/attachments",
              port,
              SIZE,
              FIX.bearer("camille@exemple.fr"),
              "Content-Type: application/octet-stream"));
      byte[] block = new byte[BLOCK];
      for (long i = 0; i < SIZE / BLOCK; i++) {
        fill(block, i);
        out.write(block);
      }
      out.flush();
      response = RawHttp.read(socket.getInputStream(), "POST");
    }
    heapGrowth = watch.heapGrowth();
    directGrowth = watch.directGrowth();

    assertThat(response.status()).isEqualTo(201);
    assertThat(response.bodyText())
        .contains("\"length\":" + SIZE)
        .contains("\"sha256\":\"" + expected + "\"");
    assertThat(UPSTREAM.requests().getFirst().header("Content-Length"))
        .isEqualTo(String.valueOf(SIZE));
    assertThat(heapGrowth).as("croissance du tas (octets)").isLessThan(HEAP_BUDGET);
    assertThat(directGrowth)
        .as("croissance des tampons directs (octets)")
        .isLessThan(DIRECT_BUDGET);
  }

  @Test
  @DisplayName(
      "SC-GW-002 / NF-GW-3 — téléchargement de 100 Mio (GET content) relayé en flux, octets identiques, mémoire stable")
  void hundredMebibyteDownloadStreams() throws Exception {
    String expected = expectedHash();
    MessageDigest sha = sha256();
    long received = 0;
    long heapGrowth;
    long directGrowth;
    String contentLength;
    MemoryWatch watch = new MemoryWatch();
    try (watch;
        Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(120_000);
      socket
          .getOutputStream()
          .write(
              RawHttp.head(
                  "GET", "/api/attachments/1/content", port, -1, FIX.bearer("camille@exemple.fr")));
      socket.getOutputStream().flush();
      InputStream in = new java.io.BufferedInputStream(socket.getInputStream(), BLOCK);
      assertThat(RawHttp.readLine(in)).contains("200");
      String line;
      contentLength = null;
      while ((line = RawHttp.readLine(in)) != null && !line.isEmpty()) {
        if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
          contentLength = line.substring(line.indexOf(':') + 1).strip();
        }
      }
      byte[] buf = new byte[BLOCK];
      int n;
      while ((n = in.read(buf)) > 0) {
        sha.update(buf, 0, n);
        received += n;
      }
    }
    heapGrowth = watch.heapGrowth();
    directGrowth = watch.directGrowth();

    assertThat(received).isEqualTo(SIZE);
    assertThat(HexFormat.of().formatHex(sha.digest())).isEqualTo(expected);
    assertThat(contentLength)
        .as("Content-Length de l'amont conservé")
        .isEqualTo(String.valueOf(SIZE));
    assertThat(heapGrowth).as("croissance du tas (octets)").isLessThan(HEAP_BUDGET);
    assertThat(directGrowth)
        .as("croissance des tampons directs (octets)")
        .isLessThan(DIRECT_BUDGET);
  }
}
