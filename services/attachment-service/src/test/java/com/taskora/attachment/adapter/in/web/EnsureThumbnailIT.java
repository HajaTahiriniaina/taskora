package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4Data;
import com.taskora.attachment.support.T4Data.Pic;
import com.taskora.attachment.support.T4Storage;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-064 — miniature, pilote local. */
class EnsureThumbnailIT extends EnsureThumbnailContract {
  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    configure(r, localDriver());
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 ligne image/png dont l'objet est un JPEG assez grand : thumbKey null, ligne"
          + " inchangée")
  void declaredTypeDiffersFromContent() {
    byte[] jpeg = T2Images.jpeg(1200, 900);
    // Témoin : déclarés image/jpeg, ces mêmes octets donnent bien une miniature.
    Pic matching = T4Data.pic(storage().store(), "j.jpg", "image/jpeg", jpeg, null);
    Resp witness = ensure(matching.id());
    assertThat(witness.status()).as("corps %s", witness.text()).isEqualTo(200);
    assertThat(T4Data.thumbKey(matching.id())).isNotNull().matches(T4Data.THUMB_KEY);

    Pic pic = T4Data.pic(storage().store(), "p.png", "image/png", jpeg, null);
    Map<String, Object> row = new HashMap<>(T2Data.row(pic.id()));
    Set<String> before = storage().keys();

    Resp r = ensure(pic.id());

    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.text()).isEqualTo("{\"thumbKey\":null}");
    assertThat(T2Data.row(pic.id())).isEqualTo(row);
    assertThat(storage().keys()).isEqualTo(before);
  }

  /** PNG dont l'en-tête {@code IHDR} annonce d'autres dimensions (la sonde ignore le CRC). */
  private static byte[] forgedPng(int width, int height) {
    byte[] png = T2Images.png(32, 32);
    ByteBuffer.wrap(png).putInt(16, width).putInt(20, height);
    return png;
  }

  /** Deux appels : null à chaque fois, sans copie ni flux complet de l'original, sans écriture. */
  private void refusedFromTheHeaderAlone(Pic pic) {
    Map<String, Object> row = new HashMap<>(T2Data.row(pic.id()));
    Set<String> before = storage().keys();
    T4Storage.reset();

    for (int i = 0; i < 2; i++) {
      Resp r = ensure(pic.id());
      assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
      assertThat(r.text()).isEqualTo("{\"thumbKey\":null}");
    }

    assertThat(T2Data.row(pic.id())).isEqualTo(row);
    assertThat(storage().keys()).isEqualTo(before);
    assertThat(T4Storage.calls())
        .extracting(T4Storage.Call::method)
        .doesNotContain("download", "openStream", "put");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 A-ATT-27 image de plus de 60 Mpx appelée deux fois : null, original jamais"
          + " téléchargé")
  void tooManyPixelsIsNeverDownloaded() {
    refusedFromTheHeaderAlone(
        T4Data.pic(storage().store(), "big.png", "image/png", forgedPng(10_000, 7_000), null));
  }

  @Test
  @DisplayName("SC-ATTACH-064 A-ATT-27 petite image légère : null, original jamais téléchargé")
  void smallLightImageIsNeverDownloaded() {
    refusedFromTheHeaderAlone(
        T4Data.pic(storage().store(), "s.png", "image/png", T2Images.flatPng(300, 200), null));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 A-ATT-27 en-tête d'un autre type que la ligne : null, original jamais"
          + " téléchargé")
  void otherHeaderTypeIsNeverDownloaded() {
    refusedFromTheHeaderAlone(
        T4Data.pic(storage().store(), "p.png", "image/png", T2Images.jpeg(1200, 900), null));
  }
}
