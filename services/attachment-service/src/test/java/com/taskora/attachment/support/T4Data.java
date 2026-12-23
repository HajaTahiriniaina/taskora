package com.taskora.attachment.support;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Pièces jointes de T4 (miniature à la demande) sur le monde de {@link T2Data#world()}. */
public final class T4Data {
  public static final String THUMB_KEY = "^\\d{4}/\\d{2}/[a-f0-9]{32}/thumb\\.webp$";
  private static final AtomicInteger IDS = new AtomicInteger(9700);

  private T4Data() {}

  /** Ligne créée. */
  public record Pic(int id, String key) {}

  /** Ligne seule, sans objet. */
  public static Pic row(int card, String key, String mime, String thumbKey) {
    int id = IDS.incrementAndGet();
    T2Data.attachmentBy(id, card, "piece-" + id, key, T2Data.ALICE, thumbKey, null);
    AttachmentDatabase.rootExecute(
        List.of("UPDATE taskora.attachment SET mime_type = '" + mime + "' WHERE id = " + id));
    return new Pic(id, key);
  }

  /** Ligne et objet, sur la carte normale. */
  public static Pic pic(
      T1Data.Store store, String name, String mime, byte[] bytes, String thumbKey) {
    String key = T1Data.key(name);
    store.put(key, bytes);
    return row(T2Data.CARD, key, mime, thumbKey);
  }

  /** PNG 1200 × 900 sans miniature. */
  public static Pic png(T1Data.Store store) {
    return pic(store, "photo.png", "image/png", T2Images.png(1200, 900), null);
  }

  public static String thumbKey(int id) {
    return (String) T2Data.row(id).get("thumb_key");
  }
}
