package com.taskora.attachment.domain.model;

/** {@code DocumentPreview::supports} : les 27 extensions de {@code DocumentPreview::OFFICE}. */
public final class OfficePreview {
  private OfficePreview() {}

  /**
   * Aperçu PDF possible pour cette extension.
   *
   * @param extension extension (déjà en minuscules par {@link AttachmentNaming#extension})
   * @return vrai si l'extension est bureautique
   */
  public static boolean supports(String extension) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
