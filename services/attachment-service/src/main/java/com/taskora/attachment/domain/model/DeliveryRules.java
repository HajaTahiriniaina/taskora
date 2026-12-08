package com.taskora.attachment.domain.model;

import java.util.Map;

/** {@code Uploads::delivery} : tables {@code INLINE} et {@code MEDIA} (A-ATT-4 point 5). */
public final class DeliveryRules {
  /** {@code Uploads::MEDIA} : audio et vidéo joués dans le navigateur, type imposé. */
  private static final Map<String, String> MEDIA =
      Map.ofEntries(
          Map.entry("mp4", "video/mp4"),
          Map.entry("m4v", "video/mp4"),
          Map.entry("mov", "video/mp4"),
          Map.entry("webm", "video/webm"),
          Map.entry("ogv", "video/ogg"),
          Map.entry("mp3", "audio/mpeg"),
          Map.entry("m4a", "audio/mp4"),
          Map.entry("aac", "audio/aac"),
          Map.entry("wav", "audio/wav"),
          Map.entry("oga", "audio/ogg"),
          Map.entry("ogg", "audio/ogg"),
          Map.entry("opus", "audio/ogg"),
          Map.entry("flac", "audio/flac"),
          Map.entry("weba", "audio/webm"));

  private static final DeliveryRule DOWNLOAD = new DeliveryRule(false, "application/octet-stream");

  private DeliveryRules() {}

  /**
   * Diffusion d'une clé d'après son extension.
   *
   * @param key clé de stockage
   * @return mode et type
   */
  public static DeliveryRule of(String key) {
    String ext = PhpString.asciiLower(PhpPathinfo.extension(key));
    String type = StorageKeyFactory.INLINE.get(ext);
    if (type == null) {
      type = MEDIA.get(ext);
    }
    return type == null ? DOWNLOAD : new DeliveryRule(true, type);
  }
}
