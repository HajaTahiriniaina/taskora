package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-014 (deux envois simultanés acceptés) et SC-ATTACH-052 (DV-17) — limiteur de
 * concurrence de {@code ATTACHMENT_UPLOAD_CONCURRENCY} (ici 2 places) : une place est prise avant
 * la lecture du corps, libérée quand la connexion se ferme ; au-delà, l'attente dure jusqu'à 120 s
 * puis 503 « Erreur interne du serveur. », sans objet ni ligne. Les envois qui occupent une place
 * sont des requêtes {@code Expect: 100-continue} dont le corps n'est jamais envoyé : la réponse
 * {@code 100 Continue} prouve que le service a pris la place et commence à lire le corps.
 */
class UploadConcurrencyIT extends T2WebTestBase {
  private final List<Socket> held = new ArrayList<>();

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(localDriver());
    o.put("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "2");
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @AfterEach
  void release() throws IOException {
    for (Socket s : held) {
      s.close();
    }
    held.clear();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  /** Occupe une place : en-têtes envoyés, {@code 100 Continue} reçu, corps jamais envoyé. */
  private void hold(String path) throws IOException {
    Socket s = new Socket();
    s.connect(new InetSocketAddress("127.0.0.1", port), 5000);
    s.setSoTimeout(30_000);
    held.add(s);
    OutputStream out = s.getOutputStream();
    out.write(
        ("POST "
                + path
                + " HTTP/1.1\r\nHost: taskora.exemple.test\r\n"
                + "Authorization: Bearer "
                + T2Data.token(T2Data.ALICE)
                + "\r\n"
                + "Content-Type: multipart/form-data; boundary=----tenue\r\n"
                + "Content-Length: 50000000\r\nExpect: 100-continue\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    out.flush();
    InputStream in = s.getInputStream();
    StringBuilder line = new StringBuilder();
    int c;
    while ((c = in.read()) != -1 && c != '\n') {
      line.append((char) c);
    }
    assertThat(line.toString()).as("réponse intermédiaire").startsWith("HTTP/1.1 100");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-014 — deux envois simultanés (carte et texte riche) : tous deux acceptés (201)")
  void twoSimultaneousUploadsAreAccepted() {
    byte[] big = new byte[3_000_000];
    java.util.Arrays.fill(big, (byte) 'a');
    CompletableFuture<Resp> a =
        CompletableFuture.supplyAsync(
            () -> postFile(T2Data.ALICE, T2Data.CARD, "a.txt", "text/plain", big));
    CompletableFuture<Resp> b =
        CompletableFuture.supplyAsync(() -> postUpload(T2Data.BOB, "b.txt", "text/plain", big));
    assertThat(a.join().status()).isEqualTo(201);
    assertThat(b.join().status()).isEqualTo(201);
    assertThat(a.join().json().get("url").asString())
        .isNotEqualTo(b.join().json().get("url").asString());
  }

  @Test
  @Timeout(90)
  @DisplayName(
      "SC-ATTACH-052 — une place occupée par une connexion coupée est rendue : le troisième envoi, en attente, passe en 201")
  void slotIsReleasedWhenAConnectionDrops() throws IOException {
    hold("/api/uploads");
    hold(attachmentsOf(T2Data.CARD));
    CompletableFuture<Resp> third =
        CompletableFuture.supplyAsync(
            () -> postUpload(T2Data.ALICE, "t.txt", "text/plain", ascii("texte")));
    await()
        .during(Duration.ofSeconds(2))
        .atMost(Duration.ofSeconds(5))
        .until(() -> !third.isDone());
    held.getFirst().close();
    await().atMost(Duration.ofSeconds(60)).until(third::isDone);
    assertThat(third.join().status()).isEqualTo(201);
  }

  @Test
  @Tag("volume")
  @Timeout(240)
  @DisplayName(
      "SC-ATTACH-052 — toutes les places occupées : le troisième envoi attend jusqu'à 120 s puis reçoit 503 « Erreur interne du"
          + " serveur. » (DV-17), sans objet ni ligne")
  void thirdUploadGets503AfterTheWait() throws IOException {
    hold("/api/uploads");
    hold(attachmentsOf(T2Data.CARD));
    long rows = T2Data.attachmentCount();
    java.util.Set<String> keys = storage().keys();
    Instant start = Instant.now();
    Resp r = postFile(T2Data.ALICE, T2Data.CARD, "attente.txt", "text/plain", ascii("texte"));
    Duration waited = Duration.between(start, Instant.now());
    assertJsonError(r, 503, INTERNAL);
    assertThat(waited).isBetween(Duration.ofSeconds(100), Duration.ofSeconds(135));
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(storage().keys()).isEqualTo(keys);
  }
}
