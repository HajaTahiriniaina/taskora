package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T4Data;
import com.taskora.attachment.support.T4Data.Pic;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-ATTACH-064 — miniature à la demande, commune aux deux pilotes. */
abstract class EnsureThumbnailContract extends T4WebTestBase {
  private static final String NULL_KEY = "{\"thumbKey\":null}";

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  private String thumbKeyOf(Resp r) {
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    JsonNode body = r.json();
    assertThat(body.size()).isEqualTo(1);
    JsonNode key = body.get("thumbKey");
    return key.isNull() ? null : key.asString();
  }

  private static Map<String, Object> rowWithoutThumb(int id) {
    Map<String, Object> row = new HashMap<>(T2Data.row(id));
    row.remove("thumb_key");
    return row;
  }

  private Set<String> created(Set<String> before) {
    Set<String> out = new TreeSet<>(storage().keys());
    out.removeAll(before);
    return out;
  }

  private void generates(Pic pic, int width, int height) {
    Map<String, Object> row = rowWithoutThumb(pic.id());
    Set<String> before = storage().keys();
    long activities = T2Data.activityCount();
    int outbox = T2Data.outbox().size();

    String key = thumbKeyOf(ensure(pic.id()));

    assertThat(key).as("clé créée").isNotNull().matches(T4Data.THUMB_KEY);
    assertThat(T4Data.thumbKey(pic.id())).isEqualTo(key);
    assertThat(created(before)).containsExactly(key);
    byte[] webp = storage().read(key);
    assertThat(T2Images.looksLikeWebp(webp)).isTrue();
    assertThat(T2Images.size(webp)).containsExactly(width, height);
    assertThat(rowWithoutThumb(pic.id())).isEqualTo(row);
    assertThat(T2Data.activityCount()).isEqualTo(activities);
    assertThat(T2Data.outbox()).hasSize(outbox);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 image sans miniature (PNG, JPEG, GIF, clé historique) : WebP selon T2, seule thumb_key change")
  void generatesTheThumbnail() {
    generates(T4Data.png(storage().store()), 640, 480);
    generates(
        T4Data.pic(storage().store(), "p.jpg", "image/jpeg", T2Images.jpeg(1280, 640), null),
        640,
        320);
    generates(
        T4Data.pic(storage().store(), "p.gif", "image/gif", T2Images.gif(800, 400), null),
        640,
        320);
    String legacy = T1Data.legacyKey("png");
    storage().store().put(legacy, T2Images.png(900, 900));
    generates(T4Data.row(T2Data.CARD, legacy, "image/png", null), 640, 640);
  }

  @Test
  @DisplayName("SC-ATTACH-064 orientation EXIF des JPEG appliquée comme en T2")
  void exifOrientation() {
    byte[] jpeg = T2Images.withOrientation(T2Images.jpeg(1280, 640), 6);
    generates(T4Data.pic(storage().store(), "o.jpg", "image/jpeg", jpeg, null), 320, 640);
  }

  @Test
  @DisplayName("SC-ATTACH-064 thumb_key à '' ou '0' : tenue pour absente, miniature créée")
  void emptyThumbKeys() {
    for (String empty : List.of("", "0")) {
      generates(
          T4Data.pic(storage().store(), "v.png", "image/png", T2Images.png(1200, 900), empty),
          640,
          480);
    }
  }

  @Test
  @DisplayName("SC-ATTACH-064 miniature déjà connue : rendue telle quelle, sans appel au stockage")
  void knownThumbnail() {
    String known = T1Data.key("thumb.webp");
    Pic pic = T4Data.row(T2Data.CARD, T1Data.key("p.png"), "image/png", known);
    assertThat(thumbKeyOf(ensure(pic.id()))).isEqualTo(known);
    assertThat(T4Storage.calls()).isEmpty();
    assertThat(T4Data.thumbKey(pic.id())).isEqualTo(known);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 clé qui n'est pas celle d'une image : thumb_key telle quelle, sans appel au stockage")
  void notAnImageKey() {
    for (String thumb : new String[] {null, "", "0"}) {
      Pic pic = T4Data.row(T2Data.CARD, T1Data.key("d.pdf"), "application/pdf", thumb);
      assertThat(thumbKeyOf(ensure(pic.id()))).isEqualTo(thumb);
      assertThat(T4Data.thumbKey(pic.id())).isEqualTo(thumb);
    }
    assertThat(T4Storage.calls()).isEmpty();
  }

  private void nothing(Pic pic) {
    Map<String, Object> row = new HashMap<>(T2Data.row(pic.id()));
    Set<String> before = storage().keys();
    Resp r = ensure(pic.id());
    assertThat(r.status()).as("corps %s", r.text()).isEqualTo(200);
    assertThat(r.text()).isEqualTo(NULL_KEY);
    assertThat(T2Data.row(pic.id())).isEqualTo(row);
    assertThat(storage().keys()).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 petite image, image illisible, mime_type non image : null, ligne inchangée")
  void noThumbnail() {
    nothing(T4Data.pic(storage().store(), "s.png", "image/png", T2Images.flatPng(300, 200), null));
    nothing(T4Data.pic(storage().store(), "s.png", "image/png", T2Images.flatPng(640, 640), "0"));
    nothing(
        T4Data.pic(
            storage().store(),
            "c.png",
            "image/png",
            T2Images.corruptedAfterHeader(T2Images.noisePng(900, 900)),
            null));
    nothing(
        T4Data.pic(storage().store(), "m.png", "application/pdf", T2Images.png(1200, 900), null));
    nothing(T4Data.pic(storage().store(), "m.png", "image/svg+xml", T2Images.png(1200, 900), null));
  }

  @Test
  @DisplayName("SC-ATTACH-064 original absent ou hors motif : null, ligne inchangée")
  void missingOriginal() {
    nothing(T4Data.row(T2Data.CARD, T1Data.key("absent.png"), "image/png", null));
    nothing(T4Data.row(T2Data.CARD, "legacy/x.png", "image/png", null));
    assertThat(T4Storage.keys()).doesNotContain("legacy/x.png");
  }

  @Test
  @DisplayName("SC-ATTACH-064 carte, liste ou tableau dans la corbeille, carte archivée : ignorés")
  void trashIgnored() {
    for (int card :
        new int[] {
          T2Data.CARD_ARCHIVED,
          T2Data.CARD_TRASHED,
          T2Data.CARD_LIST_TRASHED,
          T2Data.CARD_BOARD_TRASHED
        }) {
      String key = T1Data.key("t.png");
      storage().store().put(key, T2Images.png(1200, 900));
      generates(T4Data.row(card, key, "image/png", null), 640, 480);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-064 identifiant inconnu ou non canonique : 404 « Ressource introuvable. »")
  void unknownOrNonCanonicalId() {
    Pic pic = T4Data.png(storage().store());
    long before =
        AttachmentDatabase.count("SELECT COUNT(*) FROM taskora.attachment WHERE thumb_key IS NULL");
    for (String id :
        List.of(
            "999999",
            "0",
            "0" + pic.id(),
            "-1",
            "abc",
            "1.5",
            "2147483647",
            "2147483648",
            "99999999999999999999")) {
      Resp r = ensure(id);
      assertThat(r.status()).as(id).isEqualTo(404);
      assertThat(r.text()).as(id).isEqualTo(NOT_FOUND);
    }
    assertThat(T4Storage.calls()).isEmpty();
    assertThat(
            AttachmentDatabase.count(
                "SELECT COUNT(*) FROM taskora.attachment WHERE thumb_key IS NULL"))
        .isEqualTo(before);
  }
}
