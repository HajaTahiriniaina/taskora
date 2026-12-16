package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/** Règle de la clé d'aperçu « vraie » au sens de PHP (A-ATT-23). */
public final class PreviewKeyRule {
  private PreviewKeyRule() {}

  /**
   * Indique si la valeur de {@code preview_key} désigne un aperçu déjà produit.
   *
   * @param previewKey valeur lue en base
   * @return faux pour nul, {@code ''} et {@code '0'} ; vrai sinon
   */
  public static boolean isKnown(@Nullable String previewKey) {
    return previewKey != null && !PhpString.falsy(previewKey);
  }
}
