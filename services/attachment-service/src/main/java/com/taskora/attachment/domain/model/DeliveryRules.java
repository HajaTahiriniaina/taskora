package com.taskora.attachment.domain.model;

/** {@code Uploads::delivery} : tables {@code INLINE} et {@code MEDIA} (A-ATT-4 point 5). */
public final class DeliveryRules {
  private DeliveryRules() {}

  /**
   * Diffusion d'une clé d'après son extension.
   *
   * @param key clé de stockage
   * @return mode et type
   */
  public static DeliveryRule of(String key) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
