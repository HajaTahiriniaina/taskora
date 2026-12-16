package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.domain.model.ImageDimensions;
import com.taskora.attachment.domain.model.ImageHeaderProbe;
import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Tmp;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-005 — miniatures WebP des images (A-ATT-21) vues par l'API : seuils, dimensions,
 * orientation EXIF, 60 Mpx, image corrompue. Les octets de la miniature sont libres (D-ATT-9 = a) ;
 * le fichier doit être un WebP valide aux dimensions attendues. Les classes concrètes fournissent
 * le stockage.
 */
abstract class WebpThumbnailGeneratorContract extends T2WebTestBase {
  @BeforeAll
  static void world() {
    T2Data.world();
  }

  private static final String THUMB = "^\\d{4}/\\d{2}/[0-9a-f]{32}/thumb\\.webp$";

  /** Téléverse et rend le corps JSON d'un 201. */
  private JsonNode upload(String name, String mime, byte[] bytes) {
    Resp r = postFile(T2Data.ALICE, T2Data.CARD, name, mime, bytes);
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    return r.json();
  }

  /** Vérifie la miniature : clé, WebP valide, dimensions, ligne, URL. */
  private void assertThumb(JsonNode b, int width, int height) {
    assertThat(b.get("thumbUrl").isNull()).as("thumbUrl").isFalse();
    String thumbKey = keyOf(b.get("thumbUrl").asString());
    assertThat(thumbKey.matches(THUMB)).as("clé %s", thumbKey).isTrue();
    byte[] webp = storage().read(thumbKey);
    assertThat(T2Images.looksLikeWebp(webp)).as("RIFF....WEBPVP8").isTrue();
    try {
      ImageDimensions d = ImageHeaderProbe.probe(new ByteArrayInputStream(webp)).orElseThrow();
      assertThat(new int[] {d.width(), d.height()}).containsExactly(width, height);
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
    assertThat(T2Data.row(b.get("id").asLong()).get("thumb_key")).isEqualTo(thumbKey);
    if ("s3".equals(storage().driver())) {
      var o = storage().s3Options(thumbKey);
      assertThat(o.contentType()).isEqualTo("image/webp");
      assertThat(o.cacheControl()).isEqualTo("public, max-age=31536000, immutable");
      assertThat(o.serverSideEncryption()).isEqualTo("AES256");
    }
  }

  private void assertNoThumb(JsonNode b) {
    assertThat(b.get("thumbUrl").isNull()).as("thumbUrl nul").isTrue();
    assertThat(T2Data.row(b.get("id").asLong()).get("thumb_key")).isNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — JPEG 4000 × 3000, orientation EXIF 6 : thumbUrl non nul, WebP valide de 480 × 640")
  void exifRotatedJpeg() {
    byte[] jpeg = T2Images.withOrientation(T2Images.jpeg(4000, 3000), 6);
    JsonNode b = upload("paysage.jpg", "image/jpeg", jpeg);
    assertThat(b.get("image").asBoolean()).isTrue();
    assertThumb(b, 480, 640);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — orientations 3 et 8 d'un JPEG 1000 × 500 : 640 × 320 et 320 × 640 ; sans EXIF : 640 × 320")
  void otherOrientations() {
    assertThumb(
        upload("o3.jpg", "image/jpeg", T2Images.withOrientation(T2Images.jpeg(1000, 500), 3)),
        640,
        320);
    assertThumb(
        upload("o8.jpg", "image/jpeg", T2Images.withOrientation(T2Images.jpeg(1000, 500), 8)),
        320,
        640);
    assertThumb(upload("o1.jpg", "image/jpeg", T2Images.jpeg(1000, 500)), 640, 320);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — JPEG du corpus (orientation 6, 8 × 6 px, moins de 200 000 octets) : aucune miniature")
  void smallExifJpegHasNoThumb() throws IOException {
    JsonNode b =
        upload("petit.jpg", "image/jpeg", Files.readAllBytes(PhpOracle.corpus("jpeg-exif.jpg")));
    assertNoThumb(b);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — PNG 300 × 200 de moins de 200 000 octets : thumbUrl nul, aucune miniature écrite")
  void smallPngHasNoThumb() {
    Set<String> before = storage().keys();
    JsonNode b = upload("petit.png", "image/png", T2Images.flatPng(300, 200));
    assertNoThumb(b);
    assertThat(storage().keys()).hasSize(before.size() + 1);
  }

  @Test
  @DisplayName("SC-ATTACH-005 — PNG 700 × 10 : miniature de 640 × 9")
  void wideStrip() {
    assertThumb(upload("bande.png", "image/png", T2Images.flatPng(700, 10)), 640, 9);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — image de 640 px ou moins mais de 200 000 octets ou plus : miniature de même taille")
  void heavySmallImage() {
    byte[] png = T2Images.noisePng(600, 600);
    assertThat(png.length).as("fixture ≥ 200 000 octets").isGreaterThanOrEqualTo(200_000);
    assertThumb(upload("lourde.png", "image/png", png), 600, 600);
  }

  @Test
  @DisplayName("SC-ATTACH-005 — GIF 1000 × 800 : première image réduite à 640 × 512")
  void gif() {
    assertThumb(upload("anim.gif", "image/gif", T2Images.gif(1000, 800)), 640, 512);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — image de plus de 60 Mpx (en-tête seul, 70 Mpx déclarés) : 201, thumbUrl nul, aucun décodage"
          + " ni fichier temporaire de miniature")
  void overSixtyMegapixels() throws IOException {
    Set<String> tmp = T2Tmp.snapshot();
    JsonNode b =
        upload("geant.png", "image/png", Files.readAllBytes(PhpOracle.corpus("png-geant.png")));
    assertThat(b.get("image").asBoolean()).isTrue();
    assertNoThumb(b);
    assertThat(T2Tmp.snapshot()).isEqualTo(tmp);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — image corrompue après l'en-tête (1000 × 800) : 201, thumbUrl nul, original conservé")
  void corruptedImage() {
    byte[] bad = T2Images.corruptedAfterHeader(T2Images.noisePng(1000, 800));
    JsonNode b = upload("abimee.png", "image/png", bad);
    assertNoThumb(b);
    assertThat(storage().read(keyOf(b.get("url").asString()))).isEqualTo(bad);
  }
}
