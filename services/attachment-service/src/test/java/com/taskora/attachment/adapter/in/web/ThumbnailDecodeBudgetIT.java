package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2RawJpeg;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * Revue T2 B2, DV-21 — budget de décodage des miniatures vu par l'API : WebP, JPEG progressifs et
 * JPEG à balayages séparés au-delà de 12 582 912 pixels, WebP au-delà de 32 Mio, témoins sous les
 * seuils et JPEG entrelacé de 60 Mpx.
 */
class ThumbnailDecodeBudgetIT extends T2WebTestBase {
  private static final int W = 4096;
  private static final int H_AT_LIMIT = 3072;
  private static final int H_OVER = 3073;
  private static final int MIB = 1024 * 1024;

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

  private static byte[] encode(int w, int h, String mime, boolean progressive) {
    ImageWriter writer = ImageIO.getImageWritersByMIMEType(mime).next();
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
      ImageWriteParam param = writer.getDefaultWriteParam();
      if (progressive) {
        param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
      }
      if ("image/webp".equals(mime)) {
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionType("Lossy");
        param.setCompressionQuality(0.5F);
      }
      writer.setOutput(out);
      writer.write(
          null,
          new IIOImage(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), null, null),
          param);
      out.flush();
      return bytes.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } finally {
      writer.dispose();
    }
  }

  /** WebP valide porté à {@code size} octets par un bloc inconnu de zéros, taille RIFF ajustée. */
  private static byte[] paddedWebp(int size) {
    byte[] base = encode(1000, 800, "image/webp", false);
    byte[] out = Arrays.copyOf(base, size);
    ByteBuffer buffer = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
    buffer.putInt(4, size - 8);
    System.arraycopy("JUNK".getBytes(StandardCharsets.US_ASCII), 0, out, base.length, 4);
    buffer.putInt(base.length + 4, size - base.length - 8);
    return out;
  }

  private JsonNode upload(String name, String mime, byte[] bytes) {
    Set<String> before = storage().keys();
    Resp r = postFile(T2Data.ALICE, T2Data.CARD, name, mime, bytes);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    JsonNode body = r.json();
    assertThat(body.get("image").asBoolean()).as("image reconnue").isTrue();
    assertThat(storage().keys())
        .as("original, plus la miniature si elle existe")
        .hasSize(before.size() + (body.get("thumbUrl").isNull() ? 1 : 2));
    return body;
  }

  private void assertNoThumb(JsonNode b) {
    assertThat(b.get("thumbUrl").isNull()).as("thumbUrl nul").isTrue();
    assertThat(T2Data.row(b.get("id").asLong()).get("thumb_key")).isNull();
  }

  private void assertThumb(JsonNode b, int width, int height) {
    assertThat(b.get("thumbUrl").isNull()).as("thumbUrl").isFalse();
    byte[] webp = storage().read(keyOf(b.get("thumbUrl").asString()));
    assertThat(T2Images.looksLikeWebp(webp)).isTrue();
    try {
      ImageDimensions d = ImageHeaderProbe.probe(new ByteArrayInputStream(webp)).orElseThrow();
      assertThat(new int[] {d.width(), d.height()}).containsExactly(width, height);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Test
  @Timeout(120)
  @DisplayName("SC-ATTACH-005 — WebP de 4096 × 3073 (plus de 12 582 912 px) : 201, sans miniature")
  void webpOverThePixelBudget() {
    assertNoThumb(upload("grand.webp", "image/webp", encode(W, H_OVER, "image/webp", false)));
  }

  @Test
  @Timeout(120)
  @DisplayName(
      "SC-ATTACH-052 — WebP de 4096 × 3072 (12 582 912 px, à la borne) : 201, miniature de 640 × 480")
  void webpAtThePixelBudget() {
    assertThumb(
        upload("borne.webp", "image/webp", encode(W, H_AT_LIMIT, "image/webp", false)), 640, 480);
  }

  @Test
  @Timeout(120)
  @DisplayName(
      "SC-ATTACH-005 — WebP de 1000 × 800 de 33 Mio (plus de 32 Mio) : 201, sans miniature")
  void webpOverTheByteBudget() {
    assertNoThumb(upload("lourd.webp", "image/webp", paddedWebp(33 * MIB)));
  }

  @Test
  @Timeout(120)
  @DisplayName(
      "SC-ATTACH-005 — témoin : le même WebP porté à 31 Mio par le même bloc : 201, miniature de 640 × 512")
  void webpUnderTheByteBudget() {
    assertThumb(upload("temoin.webp", "image/webp", paddedWebp(31 * MIB)), 640, 512);
  }

  @Test
  @Timeout(120)
  @DisplayName("SC-ATTACH-005 — JPEG progressif de 4096 × 3073 : 201, sans miniature")
  void progressiveJpegOverTheBudget() {
    assertNoThumb(upload("prog.jpg", "image/jpeg", encode(W, H_OVER, "image/jpeg", true)));
  }

  @Test
  @Timeout(120)
  @DisplayName("SC-ATTACH-005 — témoin : JPEG progressif de 4096 × 3072 : miniature de 640 × 480")
  void progressiveJpegAtTheBudget() {
    assertThumb(
        upload("prog-borne.jpg", "image/jpeg", encode(W, H_AT_LIMIT, "image/jpeg", true)),
        640,
        480);
  }

  @Test
  @Timeout(120)
  @DisplayName(
      "SC-ATTACH-052 — JPEG baseline à balayages séparés (premier SOS : 1 composante sur 3) de 4096 × 3073 :"
          + " 201, sans miniature")
  void separateScansJpegOverTheBudget() {
    assertNoThumb(upload("balayages.jpg", "image/jpeg", T2RawJpeg.separateScans(W, H_OVER)));
  }

  @Test
  @Timeout(120)
  @DisplayName(
      "SC-ATTACH-052 — témoin : JPEG baseline à balayages séparés de 4096 × 3072 : miniature de 640 × 480")
  void separateScansJpegAtTheBudget() {
    assertThumb(
        upload("balayages-borne.jpg", "image/jpeg", T2RawJpeg.separateScans(W, H_AT_LIMIT)),
        640,
        480);
  }

  @Test
  @Timeout(180)
  @DisplayName(
      "SC-ATTACH-052 — JPEG baseline entrelacé de 7745 × 7745 (60 Mpx, sous la limite) : miniature de 640 × 640")
  void interleavedSixtyMegapixelJpeg() {
    assertThumb(upload("soixante.jpg", "image/jpeg", T2RawJpeg.interleaved(7745, 7745)), 640, 640);
  }
}
