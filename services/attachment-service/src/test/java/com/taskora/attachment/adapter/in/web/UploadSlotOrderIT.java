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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Revue T2 m3, DV-17 — la place de téléversement est prise après l'identifiant et l'accès : places
 * saturées, les refus 404 sortent sans attendre et un envoi valide attend une place.
 */
@Timeout(120)
class UploadSlotOrderIT extends T2WebTestBase {
  /** Très en dessous des 120 s d'attente d'une place, large pour une machine chargée. */
  private static final long ANSWER_SECONDS = 20;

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

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  @BeforeEach
  void saturate() throws IOException {
    hold();
    hold();
  }

  @AfterEach
  void release() throws IOException {
    for (Socket s : held) {
      s.close();
    }
    held.clear();
  }

  /** {@code 100 Continue} reçu : la place est prise, le corps n'est jamais envoyé. */
  private void hold() throws IOException {
    Socket s = new Socket();
    s.connect(new InetSocketAddress("127.0.0.1", port), 5000);
    s.setSoTimeout(30_000);
    held.add(s);
    OutputStream out = s.getOutputStream();
    out.write(
        ("POST /api/uploads HTTP/1.1\r\nHost: taskora.exemple.test\r\nAuthorization: Bearer "
                + T2Data.token(T2Data.ALICE)
                + "\r\nContent-Type: multipart/form-data; boundary=----tenue\r\n"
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

  private Resp promptly(Supplier<Resp> call) throws Exception {
    return CompletableFuture.supplyAsync(call).get(ANSWER_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  @DisplayName("SC-ATTACH-052 — places saturées, non-membre : 404 sans attendre une place")
  void nonMemberDoesNotWait() throws Exception {
    Resp r =
        promptly(() -> postFile(T2Data.EVE, T2Data.CARD, "x.txt", "text/plain", ascii("texte")));
    assertJsonError(r, 404, NOT_FOUND);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-052 — places saturées, identifiant invalide : 404 sans attendre une place")
  void invalidIdentifierDoesNotWait() throws Exception {
    Resp r =
        promptly(() ->
            com.taskora.attachment.support.T2Http.multipart(
                port,
                "/api/cards/abc/attachments",
                T2Data.token(T2Data.ALICE),
                List.of(
                    com.taskora.attachment.support.T2Http.Part.file(
                        "file", "x.txt", "text/plain", ascii("texte")))));
    assertJsonError(r, 404, NOT_FOUND);
  }

  @Test
  @DisplayName("SC-ATTACH-052 — places saturées, carte inconnue : 404 sans attendre une place")
  void unknownCardDoesNotWait() throws Exception {
    Resp r = promptly(() -> postFile(T2Data.ALICE, 99999999, "x.txt", "text/plain", ascii("t")));
    assertJsonError(r, 404, NOT_FOUND);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-052 — places saturées, envoi valide : attend, puis 201 dès qu'une place se libère")
  void validUploadWaitsThenPasses() throws Exception {
    CompletableFuture<Resp> waiting =
        CompletableFuture.supplyAsync(
            () -> postFile(T2Data.ALICE, T2Data.CARD, "attend.txt", "text/plain", ascii("texte")));
    await()
        .during(Duration.ofSeconds(2))
        .atMost(Duration.ofSeconds(10))
        .until(() -> !waiting.isDone());
    held.getFirst().close();
    Resp r = waiting.get(60, TimeUnit.SECONDS);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
  }
}
