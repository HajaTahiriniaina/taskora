package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Http.Part;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2Tmp;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-002, 014 (volet back) — limites du corps : 100 Mio exactement accepté, 100 Mio + 1
 * refusé en 400 (parité AF16), 120 Mo envoyés directement au port du service refusés en 400, corps
 * interrompu sans effet. Les cas de 100 Mio portent {@code @Tag("volume")}.
 */
class UploadLimitsIT extends T2WebTestBase {
  private static final long LIMIT = 104_857_600L;
  private static Path big;

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, java.util.function.Supplier<Object>> o =
        new java.util.LinkedHashMap<>(localDriver());
    o.put("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "4");
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @AfterAll
  static void cleanBig() throws IOException {
    if (big != null) {
      Files.deleteIfExists(big);
    }
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private static Path file(long size) {
    try {
      Path p = Files.createTempFile("att-t2-big-", ".bin");
      byte[] chunk = com.taskora.attachment.support.T1Data.pattern(1 << 20);
      try (OutputStream out = Files.newOutputStream(p)) {
        long left = size;
        while (left > 0) {
          int n = (int) Math.min(left, chunk.length);
          out.write(chunk, 0, n);
          left -= n;
        }
      }
      return p;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  @Tag("volume")
  @DisplayName(
      "SC-ATTACH-002 — 100 Mio exactement : 201, taille enregistrée = 104 857 600, objet complet")
  void exactlyOneHundredMebibytes() throws IOException {
    big = file(LIMIT);
    Resp r =
        T2Http.multipart(
            port,
            attachmentsOf(T2Data.CARD),
            T2Data.token(T2Data.ALICE),
            List.of(Part.fileFrom("file", "gros.bin", "application/octet-stream", big)));
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    assertThat(r.json().get("size").asLong()).isEqualTo(LIMIT);
    assertThat(Files.size(storage().localPath(keyOf(r.json().get("url").asString()))))
        .isEqualTo(LIMIT);
    assertThat(T2Data.row(r.json().get("id").asLong()).get("size")).isEqualTo((int) LIMIT);
  }

  @Test
  @Tag("volume")
  @DisplayName(
      "SC-ATTACH-002 — 100 Mio + 1 octet : 400 « Fichier manquant ou trop volumineux (100 Mo max). »,"
          + " aucun objet, aucune ligne, aucun fichier temporaire")
  void oneByteOver() throws IOException {
    Path over = file(LIMIT + 1);
    try {
      Set<String> keys = storage().keys();
      long rows = T2Data.attachmentCount();
      Set<String> tmp = T2Tmp.snapshot();
      Resp r =
          T2Http.multipart(
              port,
              attachmentsOf(T2Data.CARD),
              T2Data.token(T2Data.ALICE),
              List.of(Part.fileFrom("file", "trop.bin", "application/octet-stream", over)));
      assertJsonError(r, 400, MISSING_FILE);
      assertThat(storage().keys()).isEqualTo(keys);
      assertThat(T2Data.attachmentCount()).isEqualTo(rows);
      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(T2Tmp.snapshot()).isEqualTo(tmp));
    } finally {
      Files.deleteIfExists(over);
    }
  }

  @Test
  @Tag("volume")
  @DisplayName(
      "SC-ATTACH-014 — corps de 120 Mo envoyé directement au port 8080 : 400 (au-delà de 105 Mio nginx"
          + " répond 413, hors service)")
  void hundredTwentyMegabytesOnTheServicePort() throws IOException {
    Path huge = file(120_000_000L);
    try {
      Resp r =
          T2Http.multipart(
              port,
              attachmentsOf(T2Data.CARD),
              T2Data.token(T2Data.ALICE),
              List.of(Part.fileFrom("file", "enorme.bin", "application/octet-stream", huge)));
      assertThat(r.status()).isEqualTo(400);
      assertThat(r.text()).isEqualTo(MISSING_FILE);
    } finally {
      Files.deleteIfExists(huge);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-002 — corps interrompu en cours d'envoi : aucune ligne, aucun objet, aucun fichier temporaire")
  void interruptedBody() throws IOException {
    Set<String> keys = storage().keys();
    long rows = T2Data.attachmentCount();
    long acts = T2Data.activityCount();
    Set<String> tmp = T2Tmp.snapshot();
    String boundary = "----coupure";
    byte[] head =
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"coupe.bin\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8);
    byte[] some = new byte[200_000];
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress("127.0.0.1", port), 5000);
      OutputStream out = s.getOutputStream();
      out.write(
          ("POST "
                  + attachmentsOf(T2Data.CARD)
                  + " HTTP/1.1\r\nHost: taskora.exemple.test\r\n"
                  + "Authorization: Bearer "
                  + T2Data.token(T2Data.ALICE)
                  + "\r\n"
                  + "Content-Type: multipart/form-data; boundary="
                  + boundary
                  + "\r\n"
                  + "Content-Length: "
                  + (head.length + 5_000_000)
                  + "\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      out.write(head);
      out.write(some);
      out.flush();
    }
    await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(() -> assertThat(T2Tmp.snapshot()).isEqualTo(tmp));
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(T2Data.activityCount()).isEqualTo(acts);
  }
}
