package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.management.ThreadMXBean;
import com.taskora.attachment.adapter.out.image.WebpThumbnailGenerator;
import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.domain.model.ThumbnailPlan;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * Revue T2 B6, DV-21 — une image dont un côté dépasse 65 535 pixels n'a pas de miniature : le
 * lecteur PNG alloue ses tampons de ligne à la largeur source, la décision doit donc précéder
 * {@code ImageReader.read}.
 */
class ThumbnailSideLimitIT extends T2WebTestBase {
  private static final int LIMIT = 65_535;
  private static final int MIB = 1024 * 1024;

  @TempDir Path dir;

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

  /** PNG RGBA uni (tous octets nuls), écrit en flux : aucune ligne n'est matérialisée. */
  private static byte[] png(int width, int height, int bitDepth) {
    try (ByteArrayOutputStream file = new ByteArrayOutputStream()) {
      DataOutputStream out = new DataOutputStream(file);
      out.writeLong(0x89504E470D0A1A0AL);
      ByteArrayOutputStream header = new ByteArrayOutputStream();
      DataOutputStream ihdr = new DataOutputStream(header);
      ihdr.writeInt(width);
      ihdr.writeInt(height);
      ihdr.write(new byte[] {(byte) bitDepth, 6, 0, 0, 0});
      chunk(out, "IHDR", header.toByteArray());
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      try (OutputStream deflated = new DeflaterOutputStream(data)) {
        long remaining = height * (1L + (long) width * 4 * (bitDepth / 8));
        byte[] zeros = new byte[8192];
        while (remaining > 0) {
          int n = (int) Math.min(zeros.length, remaining);
          deflated.write(zeros, 0, n);
          remaining -= n;
        }
      }
      chunk(out, "IDAT", data.toByteArray());
      chunk(out, "IEND", new byte[0]);
      return file.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void chunk(DataOutputStream out, String type, byte[] data) throws IOException {
    byte[] name = type.getBytes(StandardCharsets.US_ASCII);
    CRC32 crc = new CRC32();
    crc.update(name);
    crc.update(data);
    out.writeInt(data.length);
    out.write(name);
    out.write(data);
    out.writeInt((int) crc.getValue());
  }

  private JsonNode upload(String name, int width, int height) {
    Resp r = postFile(T2Data.ALICE, T2Data.CARD, name, "image/png", png(width, height, 8));
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    JsonNode body = r.json();
    assertThat(body.get("image").asBoolean()).as("image reconnue").isTrue();
    return body;
  }

  private void assertUploadedWithoutThumb(String name, int width, int height) {
    Set<String> before = storage().keys();
    JsonNode body = upload(name, width, height);
    Set<String> added = new HashSet<>(storage().keys());
    added.removeAll(before);
    assertThat(added).as("seul l'original est ajouté").hasSize(1);
    assertThat(added).noneMatch(k -> k.endsWith("thumb.webp"));
    assertThat(body.get("thumbUrl").isNull()).as("thumbUrl nul").isTrue();
    assertThat(T2Data.row(body.get("id").asLong()).get("thumb_key")).isNull();
  }

  private void assertUploadedWithThumb(String name, int width, int height, int tw, int th)
      throws IOException {
    Set<String> before = storage().keys();
    JsonNode body = upload(name, width, height);
    Set<String> added = new HashSet<>(storage().keys());
    added.removeAll(before);
    assertThat(added).as("original et miniature").hasSize(2);
    assertThat(body.get("thumbUrl").isNull()).as("thumbUrl").isFalse();
    byte[] webp = storage().read(keyOf(body.get("thumbUrl").asString()));
    assertThat(T2Images.looksLikeWebp(webp)).isTrue();
    ImageDimensions d = ImageHeaderProbe.probe(new ByteArrayInputStream(webp)).orElseThrow();
    assertThat(new int[] {d.width(), d.height()}).containsExactly(tw, th);
  }

  @Test
  @Timeout(120)
  @DisplayName("SC-ATTACH-005 — PNG de 65 536 × 1 : 201, thumbUrl nul, aucun thumb.webp ajouté")
  void widthOverTheLimit() {
    assertUploadedWithoutThumb("large.png", LIMIT + 1, 1);
  }

  @Test
  @Timeout(120)
  @DisplayName("SC-ATTACH-005 — PNG de 1 × 65 536 : 201, thumbUrl nul, aucun thumb.webp ajouté")
  void heightOverTheLimit() {
    assertUploadedWithoutThumb("haute.png", 1, LIMIT + 1);
  }

  @Test
  @Timeout(120)
  @DisplayName("SC-ATTACH-005 — témoin : PNG de 65 535 × 2, miniature de 640 × 1")
  void widthAtTheLimit() throws IOException {
    assertUploadedWithThumb("large-borne.png", LIMIT, 2, 640, 1);
  }

  @Test
  @Timeout(120)
  @DisplayName("SC-ATTACH-005 — témoin : PNG de 2 × 65 535, miniature de 1 × 640")
  void heightAtTheLimit() throws IOException {
    assertUploadedWithThumb("haute-borne.png", 2, LIMIT, 1, 640);
  }

  /**
   * Une ligne de ce PNG pèse 16 Mo : {@code reader.read} en alloue plusieurs. Assez large pour que
   * l'allocation soit visible, assez petit pour ne pas épuiser le tas de la JVM de test.
   */
  @Test
  @Timeout(60)
  @DisplayName(
      "SC-ATTACH-052 — PNG RGBA 16 bits de 2 000 000 × 2 : refusé par l'adaptateur avant reader.read"
          + " (moins de 4 Mio alloués, une ligne en pèse 15)")
  void decisionPrecedesRowAllocation() throws IOException {
    WebpThumbnailGenerator generator = new WebpThumbnailGenerator();
    // Témoin et mise en chauffe : classes, ImageIO et libwebp chargés hors de la mesure.
    Path control = Files.write(dir.resolve("temoin.png"), png(LIMIT, 2, 16));
    Optional<Path> thumb = generator.generate(control, new ThumbnailPlan(640, 1, 1));
    assertThat(thumb).as("témoin de 65 535 × 2").isPresent();
    Files.delete(thumb.orElseThrow());
    Path wide = Files.write(dir.resolve("large.png"), png(2_000_000, 2, 16));

    ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    long before = threads.getCurrentThreadAllocatedBytes();
    Optional<Path> result = generator.generate(wide, new ThumbnailPlan(640, 1, 1));
    long allocated = threads.getCurrentThreadAllocatedBytes() - before;
    if (result.isPresent()) {
      Files.delete(result.get());
    }

    assertThat(result).as("pas de miniature").isEmpty();
    assertThat(allocated).as("octets alloués par generate").isLessThan(4L * MIB);
  }
}
